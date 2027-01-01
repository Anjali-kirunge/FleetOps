package com.fleetops.controller;

import com.fleetops.dto.IncidentDtos.NotificationLogResponse;
import com.fleetops.dto.IncidentDtos.RuleEvaluationResponse;
import com.fleetops.dto.OpsDtos.*;
import com.fleetops.repository.RuleEvaluationRepository;
import com.fleetops.service.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class OpsController {

    private final DashboardService dashboardService;
    private final ActivityLogService activityLogService;
    private final NotificationService notificationService;
    private final FaultInjectionService faultInjectionService;
    private final EventProcessingService eventProcessingService;
    private final RuleEvaluationRepository ruleEvaluationRepository;

    public OpsController(DashboardService dashboardService,
                         ActivityLogService activityLogService,
                         NotificationService notificationService,
                         FaultInjectionService faultInjectionService,
                         EventProcessingService eventProcessingService,
                         RuleEvaluationRepository ruleEvaluationRepository) {
        this.dashboardService = dashboardService;
        this.activityLogService = activityLogService;
        this.notificationService = notificationService;
        this.faultInjectionService = faultInjectionService;
        this.eventProcessingService = eventProcessingService;
        this.ruleEvaluationRepository = ruleEvaluationRepository;
    }

    @GetMapping("/dashboard/summary")
    public DashboardSummaryResponse summary() {
        return dashboardService.getSummary();
    }

    @GetMapping("/sync")
    public SyncResponse sync(@RequestParam(required = false)
                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant since) {
        return dashboardService.syncSince(since);
    }

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        HealthResponse res = dashboardService.getHealth();
        return "DOWN".equals(res.status())
                ? ResponseEntity.status(503).body(res)
                : ResponseEntity.ok(res);
    }

    @GetMapping("/activity")
    public List<ActivityLogResponse> activity(@RequestParam(defaultValue = "60") int limit,
                                              @RequestParam(required = false) String entityType) {
        return activityLogService.getRecent(limit, entityType);
    }

    @GetMapping("/evaluations/recent")
    public List<RuleEvaluationResponse> recentEvaluations(@RequestParam(defaultValue = "50") int limit) {
        return ruleEvaluationRepository.findRecent(PageRequest.of(0, Math.max(1, Math.min(limit, 200))))
                .stream().map(RuleEvaluationResponse::from).toList();
    }

    @GetMapping("/notifications")
    public List<NotificationLogResponse> notifications(@RequestParam(defaultValue = "60") int limit) {
        return notificationService.getRecent(limit);
    }

    @PostMapping("/notifications/{id}/retry")
    public NotificationLogResponse retryNotification(@PathVariable Long id) {
        return notificationService.retryNow(id);
    }

    @GetMapping("/ops/faults")
    public FaultStateResponse getFaults() {
        return dashboardService.getFaultState();
    }

    @PostMapping("/ops/faults/notification")
    public FaultStateResponse setNotificationAvailability(@RequestBody Map<String, Boolean> body) {
        boolean available = body.getOrDefault("available", true);
        faultInjectionService.setNotificationServiceAvailable(available);
        activityLogService.record("SYSTEM", "notifications",
                available ? "NOTIFICATION_GATEWAY_RESTORED" : "NOTIFICATION_GATEWAY_OUTAGE_SIMULATED",
                "OPERATOR",
                available ? "Notification gateway restored to AVAILABLE"
                        : "Simulated notification gateway outage (503) for retry/outbox testing",
                null);
        return dashboardService.getFaultState();
    }

    @PostMapping("/ops/faults/event-failures")
    public FaultStateResponse setEventFailures(@RequestBody Map<String, Integer> body) {
        int count = body.getOrDefault("count", 0);
        faultInjectionService.setInjectNextEventFailures(count);
        activityLogService.record("SYSTEM", "worker", "EVENT_FAILURE_INJECTION_SET", "OPERATOR",
                "Configured worker to fail next " + count + " event processing attempt(s)", null);
        return dashboardService.getFaultState();
    }

    @PostMapping("/ops/faults/delay")
    public FaultStateResponse setProcessingDelay(@RequestBody Map<String, Long> body) {
        long delayMs = body.getOrDefault("delayMs", 0L);
        faultInjectionService.setSimulatedProcessingDelayMs(delayMs);
        return dashboardService.getFaultState();
    }

    @PostMapping("/ops/recover-stale")
    public Map<String, Object> recoverStale() {
        int recovered = eventProcessingService.recoverStaleProcessingEvents();
        return Map.of("recovered", recovered);
    }
}
