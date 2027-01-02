package com.fleetops.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fleetops.config.FleetOpsProperties;
import com.fleetops.dto.IncidentDtos.NotificationLogResponse;
import com.fleetops.entity.Incident;
import com.fleetops.entity.NotificationLog;
import com.fleetops.entity.NotificationStatus;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.NotificationLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Transactional notification outbox service.
 * Incident creation enqueues PENDING notification rows in the same DB transaction so
 * notification provider outages never lose or roll back incidents.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationLogRepository notificationLogRepository;
    private final FaultInjectionService faultInjectionService;
    private final ActivityLogService activityLogService;
    private final FleetOpsProperties properties;
    private final ObjectMapper objectMapper;

    public NotificationService(NotificationLogRepository notificationLogRepository,
                               FaultInjectionService faultInjectionService,
                               ActivityLogService activityLogService,
                               FleetOpsProperties properties,
                               ObjectMapper objectMapper) {
        this.notificationLogRepository = notificationLogRepository;
        this.faultInjectionService = faultInjectionService;
        this.activityLogService = activityLogService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public NotificationLog enqueueIncidentNotification(Incident incident, String channel, String recipient) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("incidentId", incident.getId());
        payload.put("incidentKey", incident.getIncidentKey());
        payload.put("deviceKey", incident.getDevice().getDeviceKey());
        payload.put("ruleName", incident.getRuleNameSnapshot());
        payload.put("severity", incident.getSeverity().name());
        payload.put("status", incident.getStatus().name());
        payload.put("title", incident.getTitle());
        payload.put("triggeredAt", incident.getLastTriggeredAt().toString());

        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            json = "{\"incidentId\":" + incident.getId() + "}";
        }

        NotificationLog entry = new NotificationLog();
        entry.setIncident(incident);
        entry.setChannel(channel);
        entry.setRecipient(recipient);
        entry.setPayloadJson(json);
        entry.setStatus(NotificationStatus.PENDING);
        entry.setAttemptCount(0);
        entry.setMaxAttempts(properties.getNotifications().getMaxAttempts());
        entry.setNextRetryAt(Instant.now());
        return notificationLogRepository.save(entry);
    }

    @Transactional
    public int processDueNotifications() {
        List<NotificationLog> due = notificationLogRepository.findDueForDelivery(
                Instant.now(), PageRequest.of(0, properties.getNotifications().getBatchSize()));
        int processed = 0;
        for (NotificationLog entry : due) {
            deliverOne(entry);
            processed++;
        }
        return processed;
    }

    @Transactional
    public NotificationLogResponse retryNow(Long id) {
        NotificationLog entry = notificationLogRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Notification log " + id + " not found"));
        if (entry.getStatus() == NotificationStatus.SENT) {
            return NotificationLogResponse.from(entry);
        }
        if (entry.getStatus() == NotificationStatus.DEAD_LETTER) {
            entry.setMaxAttempts(Math.max(entry.getMaxAttempts(), entry.getAttemptCount() + 2));
        }
        entry.setStatus(NotificationStatus.PENDING);
        entry.setNextRetryAt(Instant.now());
        entry.setLastError(null);
        NotificationLog saved = notificationLogRepository.save(entry);
        deliverOne(saved);
        return NotificationLogResponse.from(saved);
    }

    @Transactional
    public void deliverOne(NotificationLog entry) {
        entry.setAttemptCount(entry.getAttemptCount() + 1);
        try {
            if (!faultInjectionService.isNotificationServiceAvailable()) {
                throw new RuntimeException("Downstream notification gateway unavailable (503 Service Unavailable)");
            }
            // Simulated outbound dispatch (structured log proves delivery attempt)
            entry.setStatus(NotificationStatus.SENT);
            entry.setSentAt(Instant.now());
            entry.setNextRetryAt(null);
            entry.setLastError(null);
            notificationLogRepository.save(entry);
            log.info("Notification delivered id={} incidentId={} channel={} recipient={} attempt={}",
                    entry.getId(), entry.getIncident().getId(), entry.getChannel(), entry.getRecipient(), entry.getAttemptCount());
        } catch (Exception ex) {
            entry.setLastError(ex.getMessage());
            if (entry.getAttemptCount() >= entry.getMaxAttempts()) {
                entry.setStatus(NotificationStatus.DEAD_LETTER);
                entry.setNextRetryAt(null);
                log.error("Notification moved to DEAD_LETTER id={} incidentId={} attempts={}: {}",
                        entry.getId(), entry.getIncident().getId(), entry.getAttemptCount(), ex.getMessage());
                activityLogService.record("NOTIFICATION", String.valueOf(entry.getId()), "NOTIFICATION_DEAD_LETTER", "SYSTEM",
                        "Notification for incident #" + entry.getIncident().getId() + " moved to DEAD_LETTER after " + entry.getAttemptCount() + " attempts", null);
            } else {
                long delaySeconds = Math.min(
                        (long) (properties.getNotifications().getBaseBackoffSeconds() * Math.pow(2, entry.getAttemptCount() - 1)),
                        120L);
                entry.setStatus(NotificationStatus.FAILED);
                entry.setNextRetryAt(Instant.now().plusSeconds(delaySeconds));
                log.warn("Notification delivery failed id={} attempt={}/{}, retry in {}s: {}",
                        entry.getId(), entry.getAttemptCount(), entry.getMaxAttempts(), delaySeconds, ex.getMessage());
            }
            notificationLogRepository.save(entry);
        }
    }

    @Transactional(readOnly = true)
    public List<NotificationLogResponse> getRecent(int limit) {
        return notificationLogRepository.findRecent(PageRequest.of(0, Math.max(1, Math.min(limit, 200))))
                .stream().map(NotificationLogResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<NotificationLogResponse> getByIncident(Long incidentId) {
        return notificationLogRepository.findByIncidentId(incidentId)
                .stream().map(NotificationLogResponse::from).toList();
    }
}
