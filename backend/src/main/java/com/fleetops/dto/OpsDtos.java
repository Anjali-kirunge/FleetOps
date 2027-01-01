package com.fleetops.dto;

import com.fleetops.entity.ActivityLog;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public class OpsDtos {

    public record ActivityLogResponse(
            Long id,
            String entityType,
            String entityId,
            String action,
            String actor,
            String summary,
            String detailsJson,
            Instant createdAt
    ) {
        public static ActivityLogResponse from(ActivityLog a) {
            return new ActivityLogResponse(
                    a.getId(),
                    a.getEntityType(),
                    a.getEntityId(),
                    a.getAction(),
                    a.getActor(),
                    a.getSummary(),
                    a.getDetailsJson(),
                    a.getCreatedAt()
            );
        }
    }

    public record NamedCount(String name, long count) {}

    public record TimeBucket(String label, long processed, long failed, long pending) {}

    public record DashboardSummaryResponse(
            Instant generatedAt,
            long totalDevices,
            long onlineDevices,
            long offlineDevices,
            long unknownDevices,
            long activeIncidents,
            long openIncidents,
            long acknowledgedIncidents,
            long resolvedIncidents,
            long criticalActiveIncidents,
            long totalEvents,
            long pendingEvents,
            long processingEvents,
            long processedEvents,
            long failedEvents,
            long deadLetterEvents,
            long outOfOrderEvents,
            long enabledRules,
            long pendingNotifications,
            long failedNotifications,
            long sentNotifications,
            boolean notificationServiceAvailable,
            Map<String, Long> activeIncidentsBySeverity,
            List<NamedCount> eventsByType,
            List<NamedCount> topDevices,
            List<NamedCount> topTriggeredRules,
            List<TimeBucket> recentThroughput
    ) {}

    public record SyncResponse(
            Instant serverTime,
            List<DeviceDtos.DeviceResponse> devices,
            List<EventDtos.EventResponse> events,
            List<IncidentDtos.IncidentResponse> incidents,
            List<ActivityLogResponse> activities,
            DashboardSummaryResponse summary
    ) {}

    public record FaultStateResponse(
            boolean notificationServiceAvailable,
            int injectNextEventFailuresRemaining,
            long simulatedProcessingDelayMs,
            int pendingEventCapacity,
            long currentPendingEvents
    ) {}

    public record HealthResponse(
            String status,
            Instant timestamp,
            String database,
            String workerId,
            long pendingQueueDepth,
            long processingCount,
            long deadLetterCount,
            int maxPendingCapacity,
            String notificationServiceStatus,
            long pendingNotifications,
            long failedNotifications,
            String version
    ) {}

    public record PageResponse<T>(
            List<T> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {}
}
