package com.fleetops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fleetops.dto.IncidentDtos.*;
import com.fleetops.entity.*;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.ActivityLogRepository;
import com.fleetops.repository.IncidentEventRepository;
import com.fleetops.repository.IncidentRepository;
import com.fleetops.repository.RuleEvaluationRepository;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository incidentEventRepository;
    private final RuleEvaluationRepository ruleEvaluationRepository;
    private final NotificationService notificationService;
    private final ActivityLogService activityLogService;
    private final ActivityLogRepository activityLogRepository;
    private final RealtimeBroadcastService broadcastService;
    private final ObjectMapper objectMapper;

    public IncidentService(IncidentRepository incidentRepository,
                           IncidentEventRepository incidentEventRepository,
                           RuleEvaluationRepository ruleEvaluationRepository,
                           NotificationService notificationService,
                           ActivityLogService activityLogService,
                           ActivityLogRepository activityLogRepository,
                           RealtimeBroadcastService broadcastService,
                           ObjectMapper objectMapper) {
        this.incidentRepository = incidentRepository;
        this.incidentEventRepository = incidentEventRepository;
        this.ruleEvaluationRepository = ruleEvaluationRepository;
        this.notificationService = notificationService;
        this.activityLogService = activityLogService;
        this.activityLogRepository = activityLogRepository;
        this.broadcastService = broadcastService;
        this.objectMapper = objectMapper;
    }

    public record IncidentUpsertResult(Incident incident, boolean created, boolean suppressedByCooldown, long cooldownRemainingSeconds) {}

    /**
     * Creates a new active incident, deduplicates into an existing OPEN/ACKNOWLEDGED incident,
     * OR suppresses re-creation during the rule's post-resolution cooldown (dedupWindowSeconds).
     * Active deduplication is backed by DB UNIQUE constraint on active_dedup_key.
     */
    @Transactional
    public IncidentUpsertResult recordTrigger(Device device,
                                              MonitoringRule rule,
                                              DeviceEvent event,
                                              String title,
                                              String description,
                                              String associationReason) {
        String dedupKey = device.getDeviceKey() + ":" + rule.getId();
        Instant now = Instant.now();
        Instant eventTs = event != null ? event.getEventTimestamp() : now;

        Optional<Incident> existingOpt = incidentRepository.findByActiveDedupKey(dedupKey);
        if (existingOpt.isPresent()) {
            Incident existing = existingOpt.get();
            existing.setTriggerCount(existing.getTriggerCount() + 1);
            existing.setLastTriggeredAt(now);
            if (existing.getLatestEventTimestamp() == null || eventTs.isAfter(existing.getLatestEventTimestamp())) {
                existing.setLatestEventTimestamp(eventTs);
            }
            existing.setDescription(description);
            Incident updated = incidentRepository.save(existing);
            associateEventIfAbsent(updated, event, associationReason);
            log.info("Deduplicated into active incident id={} key={} triggerCount={}",
                    updated.getId(), dedupKey, updated.getTriggerCount());
            broadcastService.publishIncident(IncidentResponse.from(updated));
            return new IncidentUpsertResult(updated, false, false, 0L);
        }

        // Post-resolution cooldown check (dedupWindowSeconds) prevents incident flapping after resolve
        int cooldownSeconds = rule.getDedupWindowSeconds();
        if (cooldownSeconds > 0 && rule.getId() != null && device.getId() != null) {
            Optional<Incident> lastResolvedOpt = incidentRepository
                    .findTopByDeviceIdAndRuleIdAndStatusOrderByResolvedAtDesc(
                            device.getId(), rule.getId(), IncidentStatus.RESOLVED);
            if (lastResolvedOpt.isPresent() && lastResolvedOpt.get().getResolvedAt() != null) {
                Incident lastResolved = lastResolvedOpt.get();
                Instant cooldownUntil = lastResolved.getResolvedAt().plusSeconds(cooldownSeconds);
                if (now.isBefore(cooldownUntil)) {
                    long remaining = Math.max(1L, Duration.between(now, cooldownUntil).getSeconds());
                    associateEventIfAbsent(lastResolved, event,
                            associationReason + " (suppressed during " + cooldownSeconds + "s post-resolution cooldown)");
                    log.info("Suppressed incident creation during post-resolution cooldown key={} lastResolvedId={} remaining={}s",
                            dedupKey, lastResolved.getId(), remaining);
                    return new IncidentUpsertResult(lastResolved, false, true, remaining);
                }
            }
        }

        Incident incident = new Incident();
        incident.setIncidentKey(dedupKey + ":" + now.toEpochMilli());
        incident.setDevice(device);
        incident.setRule(rule);
        incident.setRuleNameSnapshot(rule.getName());
        incident.setTitle(title.length() > 235 ? title.substring(0, 235) + "..." : title);
        incident.setDescription(description);
        incident.setSeverity(rule.getSeverity());
        incident.setStatus(IncidentStatus.OPEN);
        incident.setActiveDedupKey(dedupKey);
        incident.setTriggerCount(1);
        incident.setFirstTriggeredAt(now);
        incident.setLastTriggeredAt(now);
        incident.setLatestEventTimestamp(eventTs);

        try {
            Incident saved = incidentRepository.saveAndFlush(incident);
            associateEventIfAbsent(saved, event, associationReason);

            // Transactional outbox: enqueue notification inside same transaction as incident creation
            notificationService.enqueueIncidentNotification(saved, "WEBHOOK", "ops-alerts@fleetops.local");

            log.info("Created new incident id={} key={} severity={} device={} rule={}",
                    saved.getId(), dedupKey, saved.getSeverity(), device.getDeviceKey(), rule.getName());
            activityLogService.record("INCIDENT", String.valueOf(saved.getId()), "INCIDENT_CREATED", "SYSTEM",
                    "[" + saved.getSeverity() + "] " + saved.getTitle() + " on " + device.getDeviceKey(), null);
            broadcastService.publishIncident(IncidentResponse.from(saved));
            return new IncidentUpsertResult(saved, true, false, 0L);
        } catch (DataIntegrityViolationException race) {
            // Concurrent worker created the active incident first -> deduplicate cleanly
            Incident winner = incidentRepository.findByActiveDedupKey(dedupKey)
                    .orElseThrow(() -> race);
            winner.setTriggerCount(winner.getTriggerCount() + 1);
            winner.setLastTriggeredAt(now);
            Incident updated = incidentRepository.save(winner);
            associateEventIfAbsent(updated, event, associationReason + " (concurrent dedup)");
            broadcastService.publishIncident(IncidentResponse.from(updated));
            return new IncidentUpsertResult(updated, false, false, 0L);
        }
    }

    private void associateEventIfAbsent(Incident incident, DeviceEvent event, String reason) {
        if (event == null) return;
        if (!incidentEventRepository.existsByIncidentIdAndEventId(incident.getId(), event.getId())) {
            IncidentEvent link = new IncidentEvent();
            link.setIncident(incident);
            link.setEvent(event);
            link.setAssociationReason(reason.length() > 250 ? reason.substring(0, 250) : reason);
            incidentEventRepository.save(link);
        }
    }

    @Transactional
    public IncidentResponse acknowledge(Long id, IncidentActionRequest req) {
        Incident incident = findWithDevice(id);
        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            throw new IllegalStateException("Cannot acknowledge a RESOLVED incident");
        }
        String actor = req != null && req.actor() != null && !req.actor().isBlank() ? req.actor().trim() : "OPERATOR";
        if (incident.getStatus() == IncidentStatus.OPEN) {
            incident.setStatus(IncidentStatus.ACKNOWLEDGED);
            incident.setAcknowledgedAt(Instant.now());
            incident.setAcknowledgedBy(actor);
        }
        Incident saved = incidentRepository.save(incident);
        activityLogService.record("INCIDENT", String.valueOf(saved.getId()), "INCIDENT_ACKNOWLEDGED", actor,
                "Acknowledged incident #" + saved.getId() + " (" + saved.getTitle() + ")"
                        + (req != null && req.note() != null && !req.note().isBlank() ? " — " + req.note() : ""), null);
        IncidentResponse response = IncidentResponse.from(saved);
        broadcastService.publishIncident(response);
        return response;
    }

    @Transactional
    public IncidentResponse resolve(Long id, IncidentActionRequest req) {
        Incident incident = findWithDevice(id);
        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            return IncidentResponse.from(incident);
        }
        String actor = req != null && req.actor() != null && !req.actor().isBlank() ? req.actor().trim() : "OPERATOR";
        String note = req != null && req.note() != null ? req.note().trim() : null;
        Instant now = Instant.now();
        incident.setStatus(IncidentStatus.RESOLVED);
        if (incident.getAcknowledgedAt() == null) {
            incident.setAcknowledgedAt(now);
            incident.setAcknowledgedBy(actor);
        }
        incident.setResolvedAt(now);
        incident.setResolvedBy(actor);
        incident.setResolutionNote(note);
        // Clearing active_dedup_key allows future breaches after resolution to open a fresh incident
        incident.setActiveDedupKey(null);

        Incident saved = incidentRepository.save(incident);
        activityLogService.record("INCIDENT", String.valueOf(saved.getId()), "INCIDENT_RESOLVED", actor,
                "Resolved incident #" + saved.getId() + " (" + saved.getTitle() + ")"
                        + (note != null && !note.isBlank() ? " — " + note : ""), null);
        IncidentResponse response = IncidentResponse.from(saved);
        broadcastService.publishIncident(response);
        return response;
    }

    @Transactional(readOnly = true)
    public Page<Incident> search(IncidentStatus status, Severity severity, String deviceKey, int page, int size) {
        String key = (deviceKey == null || deviceKey.isBlank()) ? null : deviceKey.trim();
        return incidentRepository.search(status, severity, key, PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 100))));
    }

    @Transactional(readOnly = true)
    public IncidentDetailResponse getDetail(Long id) {
        Incident incident = incidentRepository.findByIdWithDeviceAndRule(id)
                .orElseThrow(() -> new ResourceNotFoundException("Incident with id " + id + " not found"));
        List<IncidentEvent> eventLinks = incidentEventRepository.findByIncidentIdWithEvent(id);
        List<RuleEvaluation> evalEntities = ruleEvaluationRepository.findByIncidentId(id, PageRequest.of(0, 100));
        List<NotificationLogResponse> notifications = notificationService.getByIncident(id);
        List<ActivityLog> incidentActivities = activityLogRepository
                .findByEntityTypeAndEntityIdOrderByCreatedAtAscIdAsc("INCIDENT", String.valueOf(id));

        RuleSnapshotResponse ruleSnapshot = buildRuleSnapshot(incident);
        List<AssociatedEventResponse> events = eventLinks.stream().map(AssociatedEventResponse::from).toList();
        List<RuleEvaluationResponse> evaluations = evalEntities.stream().map(RuleEvaluationResponse::from).toList();
        List<TimelineEntryResponse> timeline = buildInvestigationTimeline(incident, ruleSnapshot, eventLinks, evalEntities, notifications, incidentActivities);

        return new IncidentDetailResponse(
                IncidentResponse.from(incident),
                ruleSnapshot,
                events,
                evaluations,
                notifications,
                timeline
        );
    }

    @Transactional(readOnly = true)
    public List<TimelineEntryResponse> getTimeline(Long id) {
        return getDetail(id).timeline();
    }

    private RuleSnapshotResponse buildRuleSnapshot(Incident incident) {
        MonitoringRule rule = incident.getRule();
        if (rule == null) {
            return new RuleSnapshotResponse(
                    null,
                    incident.getRuleNameSnapshot(),
                    null,
                    incident.getSeverity(),
                    false,
                    true,
                    "Original monitoring rule was deleted after incident creation (name snapshot preserved).",
                    null, null, null, null, null, null, null
            );
        }
        return new RuleSnapshotResponse(
                rule.getId(),
                rule.getName(),
                rule.getRuleType(),
                rule.getSeverity(),
                rule.isEnabled(),
                false,
                RuleEvaluationService.formatConditionSummary(rule),
                rule.getThresholdValue(),
                rule.getComparisonOperator(),
                rule.getEventTypeMatch(),
                rule.getPayloadField(),
                rule.getPayloadExpectedValue(),
                rule.getTargetDeviceKey(),
                rule.getTargetDeviceType()
        );
    }

    private List<TimelineEntryResponse> buildInvestigationTimeline(Incident incident,
                                                                   RuleSnapshotResponse ruleSnapshot,
                                                                   List<IncidentEvent> eventLinks,
                                                                   List<RuleEvaluation> evalEntities,
                                                                   List<NotificationLogResponse> notifications,
                                                                   List<ActivityLog> incidentActivities) {
        List<TimelineEntryResponse> entries = new ArrayList<>();

        // 1. Real associated device events (oldest event timestamp first)
        for (IncidentEvent ie : eventLinks) {
            DeviceEvent e = ie.getEvent();
            long ingestLagSec = Duration.between(e.getEventTimestamp(), e.getReceivedAt()).getSeconds();
            String reading = extractReadingSummary(e.getPayloadJson(), e.getEventType());
            boolean delayed = e.isOutOfOrder() || ingestLagSec > 10;

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("eventId", e.getEventId());
            meta.put("deviceKey", e.getDeviceKey());
            meta.put("source", e.getSource());
            meta.put("eventType", e.getEventType());
            meta.put("eventTimestamp", e.getEventTimestamp().toString());
            meta.put("receivedAt", e.getReceivedAt().toString());
            if (e.getProcessedAt() != null) meta.put("processedAt", e.getProcessedAt().toString());
            meta.put("reading", reading);
            meta.put("payloadJson", e.getPayloadJson());
            meta.put("processingStatus", e.getProcessingStatus().name());
            meta.put("retryCount", e.getRetryCount());
            if (e.getLastError() != null) meta.put("lastError", e.getLastError());
            if (e.getWorkerId() != null) meta.put("workerId", e.getWorkerId());
            meta.put("outOfOrder", e.isOutOfOrder());
            meta.put("delaySeconds", Math.max(0L, ingestLagSec));
            meta.put("associationReason", ie.getAssociationReason());

            StringBuilder desc = new StringBuilder();
            desc.append("Device ").append(e.getDeviceKey())
                    .append(" emitted ").append(e.getEventType());
            if (reading != null) desc.append(" (").append(reading).append(")");
            desc.append(". Source: ").append(e.getSource())
                    .append(". Processing: ").append(e.getProcessingStatus());
            if (e.getRetryCount() > 0) desc.append(" (").append(e.getRetryCount()).append(" retries)");
            if (delayed) {
                desc.append(e.isOutOfOrder()
                        ? " · Delayed / OUT-OF-ORDER arrival (" + Math.max(0L, ingestLagSec) + "s lag)."
                        : " · Delayed arrival (" + ingestLagSec + "s after device timestamp).");
            }
            if (e.getLastError() != null) {
                desc.append(" · Processing error: ").append(e.getLastError());
            }

            entries.add(new TimelineEntryResponse(
                    "evt-" + e.getId(),
                    e.getEventTimestamp(),
                    "EVENT",
                    e.isOutOfOrder() ? "Delayed / Out-of-Order Device Event Received" : "Device Event Recorded",
                    desc.toString(),
                    e.getProcessingStatus().name(),
                    e.getDeviceKey(),
                    meta
            ));
        }

        // 2. Real rule evaluation trace records
        for (RuleEvaluation r : evalEntities) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("ruleName", r.getRuleName());
            meta.put("condition", ruleSnapshot.conditionSummary());
            if (ruleSnapshot.thresholdValue() != null) meta.put("threshold", ruleSnapshot.thresholdValue());
            if (ruleSnapshot.comparisonOperator() != null) meta.put("operator", ruleSnapshot.comparisonOperator().name());
            meta.put("actionTaken", r.getActionTaken().name());
            meta.put("matched", r.isMatched());
            if (r.getEvent() != null) {
                meta.put("eventId", r.getEvent().getEventId());
                meta.put("actualValue", extractReadingSummary(r.getEvent().getPayloadJson(), r.getEvent().getEventType()));
            }
            String title = switch (r.getActionTaken()) {
                case INCIDENT_CREATED -> "Rule Matched — Triggered Incident";
                case INCIDENT_DEDUPLICATED -> "Repeated Match — Deduplicated Event Attached";
                case INCIDENT_COOLDOWN_SUPPRESSED -> "Post-Resolution Cooldown — Re-creation Suppressed";
                default -> "Rule Evaluation Recorded (" + r.getActionTaken() + ")";
            };
            entries.add(new TimelineEntryResponse(
                    "eval-" + r.getId(),
                    r.getEvaluatedAt(),
                    "RULE_EVALUATION",
                    title,
                    r.getReason() + " Condition: " + ruleSnapshot.conditionSummary() + ".",
                    r.getActionTaken().name(),
                    "Rule Engine",
                    meta
            ));
        }

        // 3. Incident creation milestone
        Map<String, Object> createMeta = new LinkedHashMap<>();
        createMeta.put("incidentId", incident.getId());
        createMeta.put("severity", incident.getSeverity().name());
        createMeta.put("ruleName", incident.getRuleNameSnapshot());
        createMeta.put("condition", ruleSnapshot.conditionSummary());
        createMeta.put("deviceKey", incident.getDevice().getDeviceKey());
        createMeta.put("triggerCount", incident.getTriggerCount());
        entries.add(new TimelineEntryResponse(
                "inc-created-" + incident.getId(),
                incident.getFirstTriggeredAt(),
                "INCIDENT",
                "Incident #" + incident.getId() + " Created (" + incident.getSeverity() + ")",
                incident.getTitle() + " · Rule: " + incident.getRuleNameSnapshot()
                        + " (" + ruleSnapshot.conditionSummary() + ").",
                "OPEN",
                "SYSTEM",
                createMeta
        ));

        // 4. Notification delivery / failure records
        for (NotificationLogResponse n : notifications) {
            Instant ts = n.sentAt() != null ? n.sentAt() : (n.updatedAt() != null ? n.updatedAt() : n.createdAt());
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("notificationId", n.id());
            meta.put("channel", n.channel());
            meta.put("recipient", n.recipient());
            meta.put("attemptCount", n.attemptCount());
            meta.put("maxAttempts", n.maxAttempts());
            if (n.lastError() != null) meta.put("lastError", n.lastError());
            if (n.nextRetryAt() != null) meta.put("nextRetryAt", n.nextRetryAt().toString());
            if (n.sentAt() != null) meta.put("sentAt", n.sentAt().toString());

            String title = switch (n.status()) {
                case SENT -> "Notification Delivered (" + n.channel() + ")";
                case FAILED -> "Notification Delivery Failed — Retrying";
                case DEAD_LETTER -> "Notification Moved to Dead-Letter Queue";
                case PENDING -> "Notification Queued in Outbox";
            };
            StringBuilder desc = new StringBuilder();
            desc.append(n.channel()).append(" -> ").append(n.recipient())
                    .append(" · Attempt ").append(n.attemptCount()).append("/").append(n.maxAttempts());
            if (n.lastError() != null && !n.lastError().isBlank()) {
                desc.append(" · Error: ").append(n.lastError());
            }
            entries.add(new TimelineEntryResponse(
                    "notif-" + n.id(),
                    ts,
                    "NOTIFICATION",
                    title,
                    desc.toString(),
                    n.status().name(),
                    "Notification Outbox",
                    meta
            ));
        }

        // 5. Operator Acknowledgement (real timestamp + actor + note from activity_logs if available)
        String ackNote = incidentActivities.stream()
                .filter(a -> "INCIDENT_ACKNOWLEDGED".equals(a.getAction()))
                .map(ActivityLog::getSummary)
                .findFirst()
                .orElse(null);
        if (incident.getAcknowledgedAt() != null) {
            Map<String, Object> ackMeta = new LinkedHashMap<>();
            ackMeta.put("actor", incident.getAcknowledgedBy());
            if (ackNote != null) ackMeta.put("activitySummary", ackNote);
            entries.add(new TimelineEntryResponse(
                    "inc-ack-" + incident.getId(),
                    incident.getAcknowledgedAt(),
                    "INCIDENT",
                    "Incident Acknowledged",
                    ackNote != null ? ackNote : ("Acknowledged by " + incident.getAcknowledgedBy()),
                    "ACKNOWLEDGED",
                    incident.getAcknowledgedBy(),
                    ackMeta
            ));
        }

        // 6. Operator Resolution
        if (incident.getResolvedAt() != null) {
            Map<String, Object> resMeta = new LinkedHashMap<>();
            resMeta.put("actor", incident.getResolvedBy());
            if (incident.getResolutionNote() != null && !incident.getResolutionNote().isBlank()) {
                resMeta.put("resolutionNote", incident.getResolutionNote());
            }
            String desc = "Resolved by " + incident.getResolvedBy()
                    + (incident.getResolutionNote() != null && !incident.getResolutionNote().isBlank()
                    ? " — Note: " + incident.getResolutionNote()
                    : " (no resolution note provided).");
            entries.add(new TimelineEntryResponse(
                    "inc-res-" + incident.getId(),
                    incident.getResolvedAt(),
                    "RESOLUTION",
                    "Incident Resolved",
                    desc,
                    "RESOLVED",
                    incident.getResolvedBy(),
                    resMeta
            ));
        }

        entries.sort(Comparator.comparing(TimelineEntryResponse::timestamp)
                .thenComparingInt(e -> categoryOrder(e.category()))
                .thenComparing(TimelineEntryResponse::id));
        return entries;
    }

    private int categoryOrder(String category) {
        return switch (category) {
            case "EVENT" -> 0;
            case "RULE_EVALUATION" -> 1;
            case "INCIDENT" -> 2;
            case "NOTIFICATION" -> 3;
            case "RESOLUTION" -> 4;
            default -> 5;
        };
    }

    private String extractReadingSummary(String payloadJson, String eventType) {
        if (payloadJson == null || payloadJson.isBlank()) return null;
        try {
            JsonNode node = objectMapper.readTree(payloadJson);
            Double temp = RuleEvaluationService.extractTemperature(node);
            if (temp != null) {
                return String.format("%.2f°C", temp);
            }
            if (node.has("code")) return "code=" + node.get("code").asText();
            if (node.has("batteryPct")) return "battery=" + node.get("batteryPct").asText() + "%";
            if (node.has("door")) return "door=" + node.get("door").asText();
        } catch (Exception ignored) {}
        return eventType;
    }

    @Transactional(readOnly = true)
    public List<IncidentResponse> getByDeviceKey(String deviceKey, int limit) {
        return incidentRepository.findByDeviceKey(deviceKey, PageRequest.of(0, Math.max(1, Math.min(limit, 50))))
                .stream().map(IncidentResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<IncidentResponse> getUpdatedAfter(Instant since, int limit) {
        return incidentRepository.findUpdatedAfter(since, PageRequest.of(0, Math.max(1, Math.min(limit, 200))))
                .stream().map(IncidentResponse::from).toList();
    }

    private Incident findWithDevice(Long id) {
        return incidentRepository.findByIdWithDevice(id)
                .orElseThrow(() -> new ResourceNotFoundException("Incident with id " + id + " not found"));
    }
}
