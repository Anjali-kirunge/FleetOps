package com.fleetops.service;

import com.fleetops.config.FleetOpsProperties;
import com.fleetops.dto.DeviceDtos.DeviceResponse;
import com.fleetops.dto.EventDtos.EventResponse;
import com.fleetops.dto.IncidentDtos.IncidentResponse;
import com.fleetops.dto.OpsDtos.*;
import com.fleetops.entity.*;
import com.fleetops.repository.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class DashboardService {

    private static final DateTimeFormatter BUCKET_FMT = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);

    private final DeviceRepository deviceRepository;
    private final DeviceEventRepository eventRepository;
    private final MonitoringRuleRepository ruleRepository;
    private final IncidentRepository incidentRepository;
    private final NotificationLogRepository notificationLogRepository;
    private final ActivityLogService activityLogService;
    private final FaultInjectionService faultInjectionService;
    private final FleetOpsProperties properties;

    public DashboardService(DeviceRepository deviceRepository,
                            DeviceEventRepository eventRepository,
                            MonitoringRuleRepository ruleRepository,
                            IncidentRepository incidentRepository,
                            NotificationLogRepository notificationLogRepository,
                            ActivityLogService activityLogService,
                            FaultInjectionService faultInjectionService,
                            FleetOpsProperties properties) {
        this.deviceRepository = deviceRepository;
        this.eventRepository = eventRepository;
        this.ruleRepository = ruleRepository;
        this.incidentRepository = incidentRepository;
        this.notificationLogRepository = notificationLogRepository;
        this.activityLogService = activityLogService;
        this.faultInjectionService = faultInjectionService;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary() {
        List<IncidentStatus> activeStatuses = List.of(IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED);

        Map<String, Long> severityMap = new LinkedHashMap<>();
        for (Severity s : Severity.values()) severityMap.put(s.name(), 0L);
        for (Object[] row : incidentRepository.countActiveBySeverity()) {
            severityMap.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }

        List<NamedCount> eventsByType = eventRepository.countEventsByType().stream()
                .map(r -> new NamedCount(String.valueOf(r[0]), ((Number) r[1]).longValue()))
                .toList();

        List<NamedCount> topDevices = eventRepository.countEventsByDevice(PageRequest.of(0, 6)).stream()
                .map(r -> new NamedCount(String.valueOf(r[0]), ((Number) r[1]).longValue()))
                .toList();

        List<NamedCount> topRules = incidentRepository.countByRuleName(PageRequest.of(0, 6)).stream()
                .map(r -> new NamedCount(String.valueOf(r[0]), ((Number) r[1]).longValue()))
                .toList();

        return new DashboardSummaryResponse(
                Instant.now(),
                deviceRepository.count(),
                deviceRepository.countByStatus(DeviceStatus.ONLINE),
                deviceRepository.countByStatus(DeviceStatus.OFFLINE),
                deviceRepository.countByStatus(DeviceStatus.UNKNOWN),
                incidentRepository.countByStatusIn(activeStatuses),
                incidentRepository.countByStatus(IncidentStatus.OPEN),
                incidentRepository.countByStatus(IncidentStatus.ACKNOWLEDGED),
                incidentRepository.countByStatus(IncidentStatus.RESOLVED),
                incidentRepository.countByStatusInAndSeverity(activeStatuses, Severity.CRITICAL),
                eventRepository.count(),
                eventRepository.countByProcessingStatus(ProcessingStatus.RECEIVED),
                eventRepository.countByProcessingStatus(ProcessingStatus.PROCESSING),
                eventRepository.countByProcessingStatus(ProcessingStatus.PROCESSED),
                eventRepository.countByProcessingStatus(ProcessingStatus.FAILED),
                eventRepository.countByProcessingStatus(ProcessingStatus.DEAD_LETTER),
                eventRepository.countByOutOfOrderTrue(),
                ruleRepository.countByEnabledTrue(),
                notificationLogRepository.countByStatus(NotificationStatus.PENDING),
                notificationLogRepository.countByStatus(NotificationStatus.FAILED)
                        + notificationLogRepository.countByStatus(NotificationStatus.DEAD_LETTER),
                notificationLogRepository.countByStatus(NotificationStatus.SENT),
                faultInjectionService.isNotificationServiceAvailable(),
                severityMap,
                eventsByType,
                topDevices,
                topRules,
                buildThroughputBuckets()
        );
    }

    private List<TimeBucket> buildThroughputBuckets() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        int bucketCount = 12;
        Instant start = now.minus(bucketCount - 1L, ChronoUnit.MINUTES);
        List<DeviceEvent> recentEvents = eventRepository.findEventsSince(start);

        Map<Instant, long[]> buckets = new LinkedHashMap<>();
        for (int i = bucketCount - 1; i >= 0; i--) {
            buckets.put(now.minus(i, ChronoUnit.MINUTES), new long[3]); // processed, failed, pending
        }
        for (DeviceEvent e : recentEvents) {
            Instant key = e.getReceivedAt().truncatedTo(ChronoUnit.MINUTES);
            long[] counts = buckets.get(key);
            if (counts == null) continue;
            if (e.getProcessingStatus() == ProcessingStatus.PROCESSED) counts[0]++;
            else if (e.getProcessingStatus() == ProcessingStatus.FAILED || e.getProcessingStatus() == ProcessingStatus.DEAD_LETTER) counts[1]++;
            else counts[2]++;
        }
        List<TimeBucket> result = new ArrayList<>();
        buckets.forEach((ts, counts) -> result.add(new TimeBucket(BUCKET_FMT.format(ts), counts[0], counts[1], counts[2])));
        return result;
    }

    @Transactional(readOnly = true)
    public SyncResponse syncSince(Instant since) {
        Instant effectiveSince = since != null ? since : Instant.now().minus(15, ChronoUnit.MINUTES);
        List<DeviceResponse> devices = deviceRepository.findByUpdatedAtAfterOrderByUpdatedAtAsc(effectiveSince)
                .stream().map(DeviceResponse::from).toList();
        List<EventResponse> events = eventRepository.findByReceivedAtAfterOrderByReceivedAtAsc(effectiveSince, PageRequest.of(0, 200))
                .stream().map(EventResponse::from).toList();
        List<IncidentResponse> incidents = incidentRepository.findUpdatedAfter(effectiveSince, PageRequest.of(0, 100))
                .stream().map(IncidentResponse::from).toList();
        List<ActivityLogResponse> activities = activityLogService.getSince(effectiveSince, 100);
        return new SyncResponse(Instant.now(), devices, events, incidents, activities, getSummary());
    }

    @Transactional(readOnly = true)
    public HealthResponse getHealth() {
        String dbStatus = "UP";
        try {
            deviceRepository.count();
        } catch (Exception ex) {
            dbStatus = "DOWN";
        }
        long pending = eventRepository.countByProcessingStatus(ProcessingStatus.RECEIVED);
        long processing = eventRepository.countByProcessingStatus(ProcessingStatus.PROCESSING);
        long dlq = eventRepository.countByProcessingStatus(ProcessingStatus.DEAD_LETTER);
        boolean notifUp = faultInjectionService.isNotificationServiceAvailable();
        String overall = "UP".equals(dbStatus) ? (notifUp ? "UP" : "DEGRADED") : "DOWN";
        return new HealthResponse(
                overall,
                Instant.now(),
                dbStatus,
                properties.getWorker().getId(),
                pending,
                processing,
                dlq,
                properties.getIngestion().getMaxPendingEvents(),
                notifUp ? "UP" : "UNAVAILABLE",
                notificationLogRepository.countByStatus(NotificationStatus.PENDING),
                notificationLogRepository.countByStatus(NotificationStatus.FAILED)
                        + notificationLogRepository.countByStatus(NotificationStatus.DEAD_LETTER),
                "1.0.0"
        );
    }

    @Transactional(readOnly = true)
    public FaultStateResponse getFaultState() {
        long pending = eventRepository.countByProcessingStatusIn(List.of(ProcessingStatus.RECEIVED, ProcessingStatus.PROCESSING));
        return new FaultStateResponse(
                faultInjectionService.isNotificationServiceAvailable(),
                faultInjectionService.getInjectNextEventFailuresRemaining(),
                faultInjectionService.getSimulatedProcessingDelayMs(),
                properties.getIngestion().getMaxPendingEvents(),
                pending
        );
    }
}
