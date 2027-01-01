package com.fleetops.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fleetops.config.FleetOpsProperties;
import com.fleetops.dto.EventDtos.*;
import com.fleetops.entity.Device;
import com.fleetops.entity.DeviceEvent;
import com.fleetops.entity.ProcessingStatus;
import com.fleetops.exception.BackpressureException;
import com.fleetops.exception.BadRequestException;
import com.fleetops.repository.DeviceEventRepository;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class EventIngestionService {

    private static final Logger log = LoggerFactory.getLogger(EventIngestionService.class);

    private final DeviceEventRepository eventRepository;
    private final DeviceService deviceService;
    private final RealtimeBroadcastService broadcastService;
    private final FleetOpsProperties properties;
    private final ObjectMapper objectMapper;

    public EventIngestionService(DeviceEventRepository eventRepository,
                                 DeviceService deviceService,
                                 RealtimeBroadcastService broadcastService,
                                 FleetOpsProperties properties,
                                 ObjectMapper objectMapper) {
        this.eventRepository = eventRepository;
        this.deviceService = deviceService;
        this.broadcastService = broadcastService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public IngestEventResponse ingestSingle(IngestEventRequest req) {
        validateSemantics(req);

        // Idempotency fast path: return 200 OK duplicate response without double-processing
        Optional<DeviceEvent> existing = eventRepository.findByEventId(req.eventId().trim());
        if (existing.isPresent()) {
            DeviceEvent dup = existing.get();
            log.info("Duplicate event suppressed eventId={} deviceKey={} status={}",
                    dup.getEventId(), dup.getDeviceKey(), dup.getProcessingStatus());
            return new IngestEventResponse(
                    dup.getEventId(), dup.getId(), dup.getDeviceKey(),
                    dup.getProcessingStatus(), true, dup.isOutOfOrder(),
                    "Duplicate event ignored (idempotent)", dup.getReceivedAt());
        }

        // Backpressure protection: reject excess load gracefully when durable pending queue exceeds capacity
        long pending = eventRepository.countByProcessingStatusIn(List.of(ProcessingStatus.RECEIVED, ProcessingStatus.PROCESSING));
        int maxPending = properties.getIngestion().getMaxPendingEvents();
        if (pending >= maxPending) {
            throw new BackpressureException(
                    "Ingestion capacity exceeded (" + pending + "/" + maxPending + " pending events). Retry after backoff.",
                    5);
        }

        Device device = deviceService.getOrAutoRegister(req.deviceKey().trim(), req.source().trim());
        boolean outOfOrder = device.getLastEventAt() != null && req.timestamp().isBefore(device.getLastEventAt());

        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(req.payload());
        } catch (Exception ex) {
            throw new BadRequestException("Event payload could not be serialized to valid JSON");
        }

        DeviceEvent event = new DeviceEvent();
        event.setEventId(req.eventId().trim());
        event.setDevice(device);
        event.setDeviceKey(device.getDeviceKey());
        event.setEventType(req.eventType().trim().toUpperCase());
        event.setSource(req.source().trim());
        event.setEventTimestamp(req.timestamp());
        event.setReceivedAt(Instant.now());
        event.setPayloadJson(payloadJson);
        event.setProcessingStatus(ProcessingStatus.RECEIVED);
        event.setOutOfOrder(outOfOrder);

        try {
            DeviceEvent saved = eventRepository.saveAndFlush(event);
            log.info("Accepted event eventId={} deviceKey={} type={} outOfOrder={}",
                    saved.getEventId(), saved.getDeviceKey(), saved.getEventType(), saved.isOutOfOrder());
            broadcastService.publishEvent(EventResponse.from(saved));
            return new IngestEventResponse(
                    saved.getEventId(), saved.getId(), saved.getDeviceKey(),
                    saved.getProcessingStatus(), false, saved.isOutOfOrder(),
                    outOfOrder ? "Accepted (flagged out-of-order)" : "Accepted for async processing",
                    saved.getReceivedAt());
        } catch (DataIntegrityViolationException race) {
            // Concurrent duplicate delivery caught by UNIQUE(event_id)
            DeviceEvent dup = eventRepository.findByEventId(req.eventId().trim())
                    .orElseThrow(() -> race);
            return new IngestEventResponse(
                    dup.getEventId(), dup.getId(), dup.getDeviceKey(),
                    dup.getProcessingStatus(), true, dup.isOutOfOrder(),
                    "Duplicate event ignored concurrently (idempotent)", dup.getReceivedAt());
        }
    }

    public BatchIngestResponse ingestBatch(BatchIngestRequest request) {
        if (request.events().size() > properties.getIngestion().getMaxBatchSize()) {
            throw new BadRequestException("Batch size " + request.events().size()
                    + " exceeds max allowed " + properties.getIngestion().getMaxBatchSize());
        }
        int accepted = 0;
        int duplicates = 0;
        int rejected = 0;
        List<IngestEventResponse> results = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (IngestEventRequest item : request.events()) {
            try {
                IngestEventResponse res = ingestSingle(item);
                results.add(res);
                if (res.duplicate()) duplicates++;
                else accepted++;
            } catch (BackpressureException bp) {
                rejected++;
                errors.add(item.eventId() + ": " + bp.getMessage());
            } catch (Exception ex) {
                rejected++;
                errors.add(item.eventId() + ": " + ex.getMessage());
            }
        }
        return new BatchIngestResponse(request.events().size(), accepted, duplicates, rejected, results, errors);
    }

    private void validateSemantics(IngestEventRequest req) {
        if (req.payload() == null || req.payload().isEmpty()) {
            throw new BadRequestException("payload must be a non-empty JSON object");
        }
        // Reject absurdly far future timestamps (> 24h ahead)
        if (req.timestamp().isAfter(Instant.now().plusSeconds(86400))) {
            throw new BadRequestException("Event timestamp cannot be more than 24 hours in the future");
        }
    }
}
