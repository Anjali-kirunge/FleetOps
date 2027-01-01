package com.fleetops.dto;

import com.fleetops.entity.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public class IncidentDtos {

    public record IncidentActionRequest(
            String actor,
            String note
    ) {}

    public record IncidentResponse(
            Long id,
            String incidentKey,
            Long deviceId,
            String deviceKey,
            String deviceName,
            String deviceType,
            String deviceLocation,
            Long ruleId,
            String ruleName,
            String title,
            String description,
            Severity severity,
            IncidentStatus status,
            int triggerCount,
            Instant firstTriggeredAt,
            Instant lastTriggeredAt,
            Instant latestEventTimestamp,
            Instant acknowledgedAt,
            String acknowledgedBy,
            Instant resolvedAt,
            String resolvedBy,
            String resolutionNote,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static IncidentResponse from(Incident i) {
            Device d = i.getDevice();
            return new IncidentResponse(
                    i.getId(),
                    i.getIncidentKey(),
                    d.getId(),
                    d.getDeviceKey(),
                    d.getName(),
                    d.getDeviceType(),
                    d.getLocation(),
                    i.getRule() != null ? i.getRule().getId() : null,
                    i.getRuleNameSnapshot(),
                    i.getTitle(),
                    i.getDescription(),
                    i.getSeverity(),
                    i.getStatus(),
                    i.getTriggerCount(),
                    i.getFirstTriggeredAt(),
                    i.getLastTriggeredAt(),
                    i.getLatestEventTimestamp(),
                    i.getAcknowledgedAt(),
                    i.getAcknowledgedBy(),
                    i.getResolvedAt(),
                    i.getResolvedBy(),
                    i.getResolutionNote(),
                    i.getCreatedAt(),
                    i.getUpdatedAt()
            );
        }
    }

    public record AssociatedEventResponse(
            Long eventDbId,
            String eventId,
            String deviceKey,
            String eventType,
            String source,
            Instant eventTimestamp,
            Instant receivedAt,
            Instant processedAt,
            boolean outOfOrder,
            ProcessingStatus processingStatus,
            int retryCount,
            Instant nextRetryAt,
            String lastError,
            String workerId,
            String payloadJson,
            String associationReason,
            Instant associatedAt
    ) {
        public static AssociatedEventResponse from(IncidentEvent ie) {
            DeviceEvent e = ie.getEvent();
            return new AssociatedEventResponse(
                    e.getId(),
                    e.getEventId(),
                    e.getDeviceKey(),
                    e.getEventType(),
                    e.getSource(),
                    e.getEventTimestamp(),
                    e.getReceivedAt(),
                    e.getProcessedAt(),
                    e.isOutOfOrder(),
                    e.getProcessingStatus(),
                    e.getRetryCount(),
                    e.getNextRetryAt(),
                    e.getLastError(),
                    e.getWorkerId(),
                    e.getPayloadJson(),
                    ie.getAssociationReason(),
                    ie.getAssociatedAt()
            );
        }
    }

    public record RuleEvaluationResponse(
            Long id,
            Long eventDbId,
            String eventId,
            String deviceKey,
            Long ruleId,
            String ruleName,
            boolean matched,
            RuleAction actionTaken,
            String reason,
            Long incidentId,
            Instant evaluatedAt
    ) {
        public static RuleEvaluationResponse from(RuleEvaluation r) {
            return new RuleEvaluationResponse(
                    r.getId(),
                    r.getEvent() != null ? r.getEvent().getId() : null,
                    r.getEvent() != null ? r.getEvent().getEventId() : null,
                    r.getDevice().getDeviceKey(),
                    r.getRule() != null ? r.getRule().getId() : null,
                    r.getRuleName(),
                    r.isMatched(),
                    r.getActionTaken(),
                    r.getReason(),
                    r.getIncident() != null ? r.getIncident().getId() : null,
                    r.getEvaluatedAt()
            );
        }
    }

    public record NotificationLogResponse(
            Long id,
            Long incidentId,
            String incidentTitle,
            String channel,
            String recipient,
            String payloadJson,
            NotificationStatus status,
            int attemptCount,
            int maxAttempts,
            Instant nextRetryAt,
            String lastError,
            Instant sentAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static NotificationLogResponse from(NotificationLog n) {
            return new NotificationLogResponse(
                    n.getId(),
                    n.getIncident().getId(),
                    n.getIncident().getTitle(),
                    n.getChannel(),
                    n.getRecipient(),
                    n.getPayloadJson(),
                    n.getStatus(),
                    n.getAttemptCount(),
                    n.getMaxAttempts(),
                    n.getNextRetryAt(),
                    n.getLastError(),
                    n.getSentAt(),
                    n.getCreatedAt(),
                    n.getUpdatedAt()
            );
        }
    }

    public record RuleSnapshotResponse(
            Long ruleId,
            String ruleName,
            RuleType ruleType,
            Severity severity,
            boolean enabled,
            boolean ruleDeleted,
            String conditionSummary,
            Double thresholdValue,
            ComparisonOperator comparisonOperator,
            String eventTypeMatch,
            String payloadField,
            String payloadExpectedValue,
            String targetDeviceKey,
            String targetDeviceType
    ) {}

    public record TimelineEntryResponse(
            String id,
            Instant timestamp,
            String category,
            String title,
            String description,
            String status,
            String actor,
            Map<String, Object> metadata
    ) {}

    public record IncidentDetailResponse(
            IncidentResponse incident,
            RuleSnapshotResponse ruleSnapshot,
            List<AssociatedEventResponse> events,
            List<RuleEvaluationResponse> evaluations,
            List<NotificationLogResponse> notifications,
            List<TimelineEntryResponse> timeline
    ) {}
}
