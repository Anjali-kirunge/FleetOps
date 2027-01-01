package com.fleetops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fleetops.config.FleetOpsProperties;
import com.fleetops.dto.DeviceDtos.DeviceResponse;
import com.fleetops.dto.EventDtos.EventResponse;
import com.fleetops.entity.Device;
import com.fleetops.entity.DeviceEvent;
import com.fleetops.entity.DeviceStatus;
import com.fleetops.entity.ProcessingStatus;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.DeviceEventRepository;
import com.fleetops.repository.DeviceRepository;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Reliable durable event processor with transactional claiming, retry with exponential backoff,
 * dead-letter queue (DLQ), manual replay, and stale-lock crash recovery.
 */
@Service
public class EventProcessingService {

    private static final Logger log = LoggerFactory.getLogger(EventProcessingService.class);

    private final DeviceEventRepository eventRepository;
    private final DeviceRepository deviceRepository;
    private final RuleEvaluationService ruleEvaluationService;
    private final FaultInjectionService faultInjectionService;
    private final ActivityLogService activityLogService;
    private final RealtimeBroadcastService broadcastService;
    private final FleetOpsProperties properties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public EventProcessingService(DeviceEventRepository eventRepository,
                                  DeviceRepository deviceRepository,
                                  RuleEvaluationService ruleEvaluationService,
                                  FaultInjectionService faultInjectionService,
                                  ActivityLogService activityLogService,
                                  RealtimeBroadcastService broadcastService,
                                  FleetOpsProperties properties,
                                  ObjectMapper objectMapper,
                                  TransactionTemplate transactionTemplate) {
        this.eventRepository = eventRepository;
        this.deviceRepository = deviceRepository;
        this.ruleEvaluationService = ruleEvaluationService;
        this.faultInjectionService = faultInjectionService;
        this.activityLogService = activityLogService;
        this.broadcastService = broadcastService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
    }

    public int processPendingBatch() {
        int batchSize = properties.getWorker().getBatchSize();
        List<DeviceEvent> ready = eventRepository.findReadyForProcessing(Instant.now(), PageRequest.of(0, batchSize));
        int processedCount = 0;
        for (DeviceEvent event : ready) {
            Boolean done = transactionTemplate.execute(status -> claimAndProcessInternal(event.getId()));
            if (Boolean.TRUE.equals(done)) {
                processedCount++;
            }
        }
        return processedCount;
    }

    @Transactional
    public boolean claimEvent(Long eventId) {
        int claimed = eventRepository.claimEvent(eventId, properties.getWorker().getId(), Instant.now());
        return claimed > 0;
    }

    @Transactional
    public boolean claimAndProcess(Long eventDbId) {
        return claimAndProcessInternal(eventDbId);
    }

    private boolean claimAndProcessInternal(Long eventDbId) {
        int claimed = eventRepository.claimEvent(eventDbId, properties.getWorker().getId(), Instant.now());
        if (claimed == 0) {
            return false;
        }
        DeviceEvent event = eventRepository.findById(eventDbId).orElse(null);
        if (event == null) return false;
        processClaimedEvent(event);
        return true;
    }

    @Transactional
    public void processClaimedEvent(DeviceEvent event) {
        try {
            long delay = faultInjectionService.getSimulatedProcessingDelayMs();
            if (delay > 0) {
                Thread.sleep(delay);
            }

            // Fault injection: transient worker failure toggle
            if (faultInjectionService.consumeEventFailureInjection()) {
                throw new RuntimeException("Simulated transient event-processing failure (fault injection)");
            }

            JsonNode payload = objectMapper.readTree(event.getPayloadJson());

            // Poison-pill hook for deterministic DLQ & retry testing via payload marker
            if (payload.has("simulateFailure") && payload.get("simulateFailure").asBoolean(false)) {
                throw new RuntimeException("Event marked with simulateFailure=true (poison payload)");
            }

            Device device = deviceRepository.findById(event.getDevice().getId())
                    .orElseThrow(() -> new IllegalStateException("Device missing for event " + event.getEventId()));

            Instant now = Instant.now();
            boolean wasOffline = device.getStatus() == DeviceStatus.OFFLINE;
            device.setStatus(DeviceStatus.ONLINE);
            device.setLastSeenAt(now);
            device.setOfflineSince(null);

            // Preserve latest state integrity: out-of-order replays never overwrite newer telemetry/timestamps!
            boolean isNewer = device.getLastEventAt() == null || !event.getEventTimestamp().isBefore(device.getLastEventAt());
            if (isNewer) {
                device.setLastEventAt(event.getEventTimestamp());
                Double temp = RuleEvaluationService.extractTemperature(payload);
                if (temp != null) {
                    device.setLastTemperature(temp);
                }
            } else {
                event.setOutOfOrder(true);
            }
            Device savedDevice = deviceRepository.save(device);

            if (wasOffline) {
                log.info("Device reconnected key={} via eventId={}", savedDevice.getDeviceKey(), event.getEventId());
                activityLogService.record("DEVICE", savedDevice.getDeviceKey(), "DEVICE_RECONNECTED", "SYSTEM",
                        "Device " + savedDevice.getDeviceKey() + " reconnected (event " + event.getEventId() + ")", null);
            }
            broadcastService.publishDevice(DeviceResponse.from(savedDevice));

            // Evaluate monitoring rules (creates/dedups incidents + writes RuleEvaluation trace rows)
            ruleEvaluationService.evaluateEvent(event, savedDevice);

            event.setProcessingStatus(ProcessingStatus.PROCESSED);
            event.setProcessedAt(Instant.now());
            event.setLockedAt(null);
            event.setNextRetryAt(null);
            event.setLastError(null);
            DeviceEvent savedEvent = eventRepository.save(event);
            broadcastService.publishEvent(EventResponse.from(savedEvent));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            handleFailure(event, "Worker interrupted during processing");
        } catch (Exception ex) {
            handleFailure(event, ex.getMessage());
        }
    }

    private void handleFailure(DeviceEvent event, String errorMessage) {
        int retries = event.getRetryCount() + 1;
        event.setRetryCount(retries);
        event.setLockedAt(null);
        event.setLastError(errorMessage != null ? errorMessage : "Unknown processing failure");
        int maxRetries = properties.getWorker().getMaxRetries();

        if (retries >= maxRetries) {
            event.setProcessingStatus(ProcessingStatus.DEAD_LETTER);
            event.setNextRetryAt(null);
            log.error("Event moved to DEAD_LETTER eventId={} retries={}: {}", event.getEventId(), retries, event.getLastError());
            activityLogService.record("EVENT", event.getEventId(), "EVENT_DEAD_LETTER", "SYSTEM",
                    "Event " + event.getEventId() + " moved to DEAD_LETTER after " + retries + " attempts: " + event.getLastError(), null);
        } else {
            long backoffSeconds = (long) (properties.getWorker().getBaseBackoffSeconds() * Math.pow(2, retries - 1));
            event.setProcessingStatus(ProcessingStatus.FAILED);
            event.setNextRetryAt(Instant.now().plusSeconds(Math.min(backoffSeconds, 60)));
            log.warn("Event processing failed eventId={} retry={}/{}, next retry in {}s: {}",
                    event.getEventId(), retries, maxRetries, backoffSeconds, event.getLastError());
        }
        DeviceEvent saved = eventRepository.save(event);
        broadcastService.publishEvent(EventResponse.from(saved));
    }

    /**
     * Crash/restart recovery: resets any event stuck in PROCESSING past stale-lock-seconds back to RECEIVED.
     */
    @Transactional
    public int recoverStaleProcessingEvents() {
        Instant cutoff = Instant.now().minusSeconds(properties.getWorker().getStaleLockSeconds());
        List<DeviceEvent> stale = eventRepository.findStaleProcessing(cutoff);
        for (DeviceEvent e : stale) {
            log.warn("Recovering stale PROCESSING event eventId={} lockedAt={} workerId={}",
                    e.getEventId(), e.getLockedAt(), e.getWorkerId());
            e.setProcessingStatus(ProcessingStatus.RECEIVED);
            e.setLockedAt(null);
            e.setWorkerId(null);
            e.setNextRetryAt(null);
            eventRepository.save(e);
        }
        if (!stale.isEmpty()) {
            activityLogService.record("SYSTEM", "recovery", "STALE_LOCKS_RECOVERED", "SYSTEM",
                    "Recovered " + stale.size() + " event(s) stuck in PROCESSING after worker restart/timeout", null);
        }
        return stale.size();
    }

    @Transactional
    public EventResponse retrySingleEvent(Long id) {
        DeviceEvent event = eventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event with id " + id + " not found"));
        event.setProcessingStatus(ProcessingStatus.RECEIVED);
        event.setNextRetryAt(null);
        event.setLockedAt(null);
        event.setLastError(null);
        // Keep retryCount history visible, reset to allow fresh attempt
        if (event.getRetryCount() >= properties.getWorker().getMaxRetries()) {
            event.setRetryCount(0);
        }
        DeviceEvent saved = eventRepository.save(event);
        activityLogService.record("EVENT", saved.getEventId(), "EVENT_MANUAL_RETRY", "OPERATOR",
                "Manually queued event " + saved.getEventId() + " for reprocessing", null);
        broadcastService.publishEvent(EventResponse.from(saved));
        return EventResponse.from(saved);
    }

    @Transactional
    public int retryAllFailed() {
        List<DeviceEvent> failed = eventRepository.findByProcessingStatusInOrderByUpdatedAtDesc(
                List.of(ProcessingStatus.FAILED, ProcessingStatus.DEAD_LETTER), PageRequest.of(0, 500));
        for (DeviceEvent e : failed) {
            e.setProcessingStatus(ProcessingStatus.RECEIVED);
            e.setNextRetryAt(null);
            e.setLockedAt(null);
            e.setRetryCount(0);
            e.setLastError(null);
            eventRepository.save(e);
        }
        if (!failed.isEmpty()) {
            activityLogService.record("EVENT", "batch", "EVENTS_BULK_RETRY", "OPERATOR",
                    "Re-queued " + failed.size() + " failed/dead-letter event(s) for processing", null);
        }
        return failed.size();
    }
}
