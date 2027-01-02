package com.fleetops;

import com.fleetops.dto.DeviceDtos.CreateDeviceRequest;
import com.fleetops.dto.EventDtos.BatchIngestRequest;
import com.fleetops.dto.EventDtos.IngestEventRequest;
import com.fleetops.dto.IncidentDtos.IncidentActionRequest;
import com.fleetops.dto.RuleDtos.RuleRequest;
import com.fleetops.entity.*;
import com.fleetops.exception.BackpressureException;
import com.fleetops.repository.*;
import com.fleetops.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive integration tests covering EVERY Appscrip FleetOps requirement,
 * including duplicate events, out-of-order replay, invalid/poison failures, retries, DLQ,
 * stale-lock restart recovery, backpressure, notification outage outbox recovery,
 * offline duration monitoring, rule evaluation traces, and incident deduplication.
 */
@SpringBootTest
@ActiveProfiles("test")
class FleetOpsIntegrationTest {

    @Autowired private DeviceService deviceService;
    @Autowired private RuleService ruleService;
    @Autowired private EventIngestionService ingestionService;
    @Autowired private EventProcessingService processingService;
    @Autowired private IncidentService incidentService;
    @Autowired private NotificationService notificationService;
    @Autowired private FaultInjectionService faultInjectionService;
    @Autowired private DashboardService dashboardService;
    @Autowired private DeviceHealthService healthService;
    @Autowired private RuleEvaluationService ruleEvaluationService;

    @Autowired private DeviceRepository deviceRepository;
    @Autowired private DeviceEventRepository eventRepository;
    @Autowired private MonitoringRuleRepository ruleRepository;
    @Autowired private IncidentRepository incidentRepository;
    @Autowired private IncidentEventRepository incidentEventRepository;
    @Autowired private RuleEvaluationRepository ruleEvaluationRepository;
    @Autowired private NotificationLogRepository notificationLogRepository;
    @Autowired private ActivityLogRepository activityLogRepository;

    @BeforeEach
    void resetDb() {
        faultInjectionService.resetAll();
        ruleEvaluationRepository.deleteAll();
        incidentEventRepository.deleteAll();
        notificationLogRepository.deleteAll();
        incidentRepository.deleteAll();
        eventRepository.deleteAll();
        ruleRepository.deleteAll();
        deviceRepository.deleteAll();
        activityLogRepository.deleteAll();
    }

    @Test
    @DisplayName("Full workflow: device registration -> event -> rule match -> incident -> ack -> resolve")
    void fullWorkflowEndToEnd() {
        var dev = deviceService.create(new CreateDeviceRequest(
                "cold-1", "Cold Vault 1", "TEMP_SENSOR", "BLR", "v2.0", 30, null));
        assertEquals(DeviceStatus.UNKNOWN, dev.status());

        var rule = ruleService.create(new RuleRequest(
                "High Temp > 8C", "Overheat check", RuleType.TEMPERATURE_THRESHOLD,
                Severity.CRITICAL, true, null, "TEMP_SENSOR", 8.0, ComparisonOperator.GT,
                null, null, null, 300));

        var ingestRes = ingestionService.ingestSingle(new IngestEventRequest(
                "evt-wf-1", "cold-1", "TEMPERATURE_READING", "sensor-1",
                Instant.now(), Map.of("temperature", 12.5)));
        assertFalse(ingestRes.duplicate());
        assertEquals(ProcessingStatus.RECEIVED, ingestRes.processingStatus());

        assertEquals(1, processingService.processPendingBatch());

        var updatedDevice = deviceService.getByKey("cold-1");
        assertEquals(DeviceStatus.ONLINE, updatedDevice.status());
        assertEquals(12.5, updatedDevice.lastTemperature());

        var incidents = incidentRepository.findAll();
        assertEquals(1, incidents.size());
        var inc = incidents.get(0);
        assertEquals(IncidentStatus.OPEN, inc.getStatus());
        assertEquals(Severity.CRITICAL, inc.getSeverity());
        assertEquals(1, inc.getTriggerCount());
        assertEquals(1, incidentEventRepository.countByIncidentId(inc.getId()));

        // Verify rule evaluation trace explains WHY incident was created
        var traces = ruleEvaluationRepository.findByEventId(ingestRes.id());
        assertEquals(1, traces.size());
        assertTrue(traces.get(0).isMatched());
        assertEquals(RuleAction.INCIDENT_CREATED, traces.get(0).getActionTaken());
        assertTrue(traces.get(0).getReason().contains("12.50"));

        // Verify notification outbox entry was created transactionally & sent
        assertEquals(1, notificationLogRepository.count());
        assertEquals(1, notificationService.processDueNotifications());
        assertEquals(NotificationStatus.SENT, notificationLogRepository.findAll().get(0).getStatus());

        // Acknowledge & Resolve lifecycle
        var acked = incidentService.acknowledge(inc.getId(), new IncidentActionRequest("alice", "Looking into it"));
        assertEquals(IncidentStatus.ACKNOWLEDGED, acked.status());
        assertEquals("alice", acked.acknowledgedBy());

        var resolved = incidentService.resolve(inc.getId(), new IncidentActionRequest("alice", "Compressor restarted"));
        assertEquals(IncidentStatus.RESOLVED, resolved.status());
        assertEquals("Compressor restarted", resolved.resolutionNote());

        // Resolving clears active_dedup_key so a future breach opens a new incident
        assertNull(incidentRepository.findById(inc.getId()).orElseThrow().getActiveDedupKey());
        assertEquals(rule.id(), inc.getRule().getId());
    }

    @Test
    @DisplayName("Duplicate event delivery is idempotent and never double-processes")
    void duplicateEventsAreIdempotent() {
        deviceService.create(new CreateDeviceRequest("dev-dup", "Dup Device", "TEMP_SENSOR", null, null, 30, null));
        ruleService.create(new RuleRequest(
                "Dup Rule", null, RuleType.TEMPERATURE_THRESHOLD, Severity.HIGH, true,
                "dev-dup", null, 5.0, ComparisonOperator.GT, null, null, null, 300));

        var req = new IngestEventRequest("evt-dup-1", "dev-dup", "TEMPERATURE_READING", "sim",
                Instant.now(), Map.of("temperature", 9.0));
        var first = ingestionService.ingestSingle(req);
        var second = ingestionService.ingestSingle(req);

        assertFalse(first.duplicate());
        assertTrue(second.duplicate());
        assertEquals(first.id(), second.id());
        assertEquals(1, eventRepository.count());

        processingService.processPendingBatch();
        assertEquals(1, incidentRepository.count());
        assertEquals(1, incidentRepository.findAll().get(0).getTriggerCount());
    }

    @Test
    @DisplayName("Incident deduplication associates multiple breaching events with one active incident")
    void incidentDeduplicationAndEventAssociation() {
        deviceService.create(new CreateDeviceRequest("dev-d", "D", "TEMP_SENSOR", null, null, 30, null));
        ruleService.create(new RuleRequest(
                "Temp > 10", null, RuleType.TEMPERATURE_THRESHOLD, Severity.CRITICAL, true,
                null, null, 10.0, ComparisonOperator.GT, null, null, null, 300));

        ingestionService.ingestBatch(new BatchIngestRequest(List.of(
                new IngestEventRequest("e-1", "dev-d", "TEMPERATURE_READING", "sim", Instant.now().minusSeconds(3), Map.of("temperature", 11.0)),
                new IngestEventRequest("e-2", "dev-d", "TEMPERATURE_READING", "sim", Instant.now().minusSeconds(2), Map.of("temperature", 12.0)),
                new IngestEventRequest("e-3", "dev-d", "TEMPERATURE_READING", "sim", Instant.now().minusSeconds(1), Map.of("temperature", 13.0))
        )));

        processingService.processPendingBatch();

        assertEquals(1, incidentRepository.count());
        Incident inc = incidentRepository.findAll().get(0);
        assertEquals(3, inc.getTriggerCount());
        assertEquals(3, incidentEventRepository.countByIncidentId(inc.getId()));
    }

    @Test
    @DisplayName("Out-of-order replay is flagged and does NOT regress latest device state")
    void outOfOrderPreservesLatestState() {
        deviceService.create(new CreateDeviceRequest("dev-ooo", "OOO", "TEMP_SENSOR", null, null, 30, null));
        Instant newest = Instant.now();
        Instant older = newest.minusSeconds(600);

        ingestionService.ingestSingle(new IngestEventRequest(
                "ooo-new", "dev-ooo", "TEMPERATURE_READING", "sim", newest, Map.of("temperature", 25.0)));
        processingService.processPendingBatch();

        var lateRes = ingestionService.ingestSingle(new IngestEventRequest(
                "ooo-old", "dev-ooo", "TEMPERATURE_READING", "sim", older, Map.of("temperature", 2.0)));
        assertTrue(lateRes.outOfOrder());

        processingService.processPendingBatch();

        var device = deviceService.getByKey("dev-ooo");
        assertEquals(25.0, device.lastTemperature(), "Older replayed event must NOT overwrite newer temperature");
        assertTrue(eventRepository.findByEventId("ooo-old").orElseThrow().isOutOfOrder());
    }

    @Test
    @DisplayName("Accepted event fails processing -> retries with backoff -> moves to DEAD_LETTER -> manual replay")
    void processingFailureRetryDeadLetterAndManualReplay() {
        deviceService.create(new CreateDeviceRequest("dev-f", "Fail", "TEMP_SENSOR", null, null, 30, null));

        // 1. Transient failure injected for 1 attempt -> fails once, succeeds on retry
        faultInjectionService.setInjectNextEventFailures(1);
        var transientEv = ingestionService.ingestSingle(new IngestEventRequest(
                "evt-trans", "dev-f", "HEARTBEAT", "sim", Instant.now(), Map.of("ok", true)));
        processingService.processPendingBatch();
        var afterFail = eventRepository.findById(transientEv.id()).orElseThrow();
        assertEquals(ProcessingStatus.FAILED, afterFail.getProcessingStatus());
        assertEquals(1, afterFail.getRetryCount());

        // Retry succeeds
        processingService.processPendingBatch();
        assertEquals(ProcessingStatus.PROCESSED, eventRepository.findById(transientEv.id()).orElseThrow().getProcessingStatus());

        // 2. Poison payload exceeds maxRetries (3) -> moves to DEAD_LETTER
        var poisonEv = ingestionService.ingestSingle(new IngestEventRequest(
                "evt-poison", "dev-f", "ERROR_CODE", "sim", Instant.now(), Map.of("simulateFailure", true)));
        for (int i = 0; i < 3; i++) {
            processingService.processPendingBatch();
        }
        var dlq = eventRepository.findById(poisonEv.id()).orElseThrow();
        assertEquals(ProcessingStatus.DEAD_LETTER, dlq.getProcessingStatus());
        assertEquals(3, dlq.getRetryCount());
        assertNotNull(dlq.getLastError());

        // Operator manual replay re-queues to RECEIVED
        var replayed = processingService.retrySingleEvent(dlq.getId());
        assertEquals(ProcessingStatus.RECEIVED, replayed.processingStatus());
    }

    @Test
    @DisplayName("Stale PROCESSING locks are recovered after simulated backend/worker restart")
    void staleLockRecoveryAfterCrash() {
        deviceService.create(new CreateDeviceRequest("dev-rec", "Rec", "TEMP_SENSOR", null, null, 30, null));
        var res = ingestionService.ingestSingle(new IngestEventRequest(
                "evt-stuck", "dev-rec", "HEARTBEAT", "sim", Instant.now(), Map.of("batteryPct", 88)));

        DeviceEvent stuck = eventRepository.findById(res.id()).orElseThrow();
        stuck.setProcessingStatus(ProcessingStatus.PROCESSING);
        stuck.setWorkerId("crashed-worker-9");
        stuck.setLockedAt(Instant.now().minusSeconds(120));
        eventRepository.save(stuck);

        int recovered = processingService.recoverStaleProcessingEvents();
        assertEquals(1, recovered);
        assertEquals(ProcessingStatus.RECEIVED, eventRepository.findById(res.id()).orElseThrow().getProcessingStatus());

        processingService.processPendingBatch();
        assertEquals(ProcessingStatus.PROCESSED, eventRepository.findById(res.id()).orElseThrow().getProcessingStatus());
    }

    @Test
    @DisplayName("Notification gateway outage queues retries without losing incident; delivers after recovery")
    void notificationOutageRetryAndRecovery() {
        deviceService.create(new CreateDeviceRequest("dev-n", "Notif", "EDGE_GATEWAY", null, null, 30, null));
        ruleService.create(new RuleRequest(
                "Error Event", null, RuleType.EVENT_TYPE_MATCH, Severity.CRITICAL, true,
                null, null, null, null, "ERROR_CODE", null, null, 300));

        faultInjectionService.setNotificationServiceAvailable(false);
        ingestionService.ingestSingle(new IngestEventRequest(
                "evt-n-1", "dev-n", "ERROR_CODE", "sim", Instant.now(), Map.of("code", "E_STALL")));
        processingService.processPendingBatch();

        // Incident MUST exist even though notification gateway is down
        assertEquals(1, incidentRepository.count());
        notificationService.processDueNotifications();
        NotificationLog failedLog = notificationLogRepository.findAll().get(0);
        assertEquals(NotificationStatus.FAILED, failedLog.getStatus());
        assertEquals(1, failedLog.getAttemptCount());

        // Restore gateway -> retry delivers cleanly
        faultInjectionService.setNotificationServiceAvailable(true);
        notificationService.processDueNotifications();
        NotificationLog sentLog = notificationLogRepository.findById(failedLog.getId()).orElseThrow();
        assertEquals(NotificationStatus.SENT, sentLog.getStatus());
        assertEquals(2, sentLog.getAttemptCount());
    }

    @Test
    @DisplayName("Backpressure rejects excess events when durable pending queue hits capacity")
    void backpressureLimitsIngestionBurst() {
        deviceService.create(new CreateDeviceRequest("dev-bp", "BP", "TEMP_SENSOR", null, null, 30, null));
        // max-pending-events in application-test.yml is 5
        for (int i = 0; i < 5; i++) {
            ingestionService.ingestSingle(new IngestEventRequest(
                    "bp-" + i, "dev-bp", "HEARTBEAT", "sim", Instant.now(), Map.of("i", i)));
        }
        assertThrows(BackpressureException.class, () ->
                ingestionService.ingestSingle(new IngestEventRequest(
                        "bp-overflow", "dev-bp", "HEARTBEAT", "sim", Instant.now(), Map.of("i", 99))));

        // After worker drains queue, ingestion resumes
        processingService.processPendingBatch();
        var afterDrain = ingestionService.ingestSingle(new IngestEventRequest(
                "bp-overflow", "dev-bp", "HEARTBEAT", "sim", Instant.now(), Map.of("i", 99)));
        assertFalse(afterDrain.duplicate());
    }

    @Test
    @DisplayName("Offline duration rule triggers when device exceeds offline threshold and reconnects cleanly")
    void offlineDetectionAndReconnection() {
        var dev = deviceService.create(new CreateDeviceRequest("dev-off", "Off", "TEMP_SENSOR", null, null, 10, null));
        ruleService.create(new RuleRequest(
                "Offline >= 10s", null, RuleType.DEVICE_OFFLINE_DURATION, Severity.HIGH, true,
                null, null, 10.0, ComparisonOperator.GTE, null, null, null, 300));

        Device entity = deviceRepository.findById(dev.id()).orElseThrow();
        entity.setStatus(DeviceStatus.ONLINE);
        entity.setLastSeenAt(Instant.now().minusSeconds(40));
        deviceRepository.save(entity);

        healthService.evaluateDeviceHealth();

        assertEquals(DeviceStatus.OFFLINE, deviceService.getByKey("dev-off").status());
        assertEquals(1, incidentRepository.count());

        // Device reconnects via new heartbeat
        ingestionService.ingestSingle(new IngestEventRequest(
                "evt-recon", "dev-off", "HEARTBEAT", "sim", Instant.now(), Map.of("batteryPct", 90)));
        processingService.processPendingBatch();
        assertEquals(DeviceStatus.ONLINE, deviceService.getByKey("dev-off").status());
        assertNull(deviceService.getByKey("dev-off").offlineSince());
    }

    @Test
    @DisplayName("Disabled rule records RULE_DISABLED trace explaining why no incident was created")
    void traceWhyIncidentWasNotCreated() {
        deviceService.create(new CreateDeviceRequest("dev-t", "T", "TEMP_SENSOR", null, null, 30, null));
        ruleService.create(new RuleRequest(
                "Disabled Rule", null, RuleType.EVENT_TYPE_MATCH, Severity.HIGH, false,
                null, null, null, null, "DOOR_OPEN", null, null, 300));

        var ev = ingestionService.ingestSingle(new IngestEventRequest(
                "evt-t-1", "dev-t", "DOOR_OPEN", "sim", Instant.now(), Map.of("door", "main")));
        processingService.processPendingBatch();

        assertEquals(0, incidentRepository.count());
        var traces = ruleEvaluationRepository.findByEventId(ev.id());
        assertEquals(1, traces.size());
        assertFalse(traces.get(0).isMatched());
        assertEquals(RuleAction.RULE_DISABLED, traces.get(0).getActionTaken());

        // Verify dashboard summary & health reflect real DB state
        var summary = dashboardService.getSummary();
        assertEquals(1, summary.totalDevices());
        assertEquals(1, summary.processedEvents());
        assertEquals("UP", dashboardService.getHealth().status());
    }

    @Test
    @DisplayName("Incident Investigation Timeline preserves complete chronological lifecycle from DB records")
    void incidentInvestigationTimelineCompleteLifecycle() {
        deviceService.create(new CreateDeviceRequest("DEVICE-TL", "Timeline Device", "TEMP_SENSOR", "Lab", "v1", 30, null));
        var rule = ruleService.create(new RuleRequest(
                "TL Temp > 80C", "Overheat check", RuleType.TEMPERATURE_THRESHOLD,
                Severity.CRITICAL, true, "DEVICE-TL", null, 80.0, ComparisonOperator.GT,
                null, null, null, 300));

        // Simulate notification outage so timeline records failure + retry
        faultInjectionService.setNotificationServiceAvailable(false);
        Instant now = Instant.now();
        ingestionService.ingestSingle(new IngestEventRequest(
                "tl-evt-1", "DEVICE-TL", "TEMPERATURE_READING", "sim", now, Map.of("temperature", 95.0)));
        processingService.processPendingBatch();

        // Delayed / out-of-order second breaching event (deduplicated into same incident)
        ingestionService.ingestSingle(new IngestEventRequest(
                "tl-evt-2", "DEVICE-TL", "TEMPERATURE_READING", "sim", now.minusSeconds(120), Map.of("temperature", 88.5)));
        processingService.processPendingBatch();

        Incident inc = incidentRepository.findAll().get(0);
        notificationService.processDueNotifications();
        faultInjectionService.setNotificationServiceAvailable(true);
        notificationService.processDueNotifications();

        incidentService.acknowledge(inc.getId(), new IncidentActionRequest("maya", "Checking cooling loop"));
        incidentService.resolve(inc.getId(), new IncidentActionRequest("maya", "Fan replaced"));

        var detail = incidentService.getDetail(inc.getId());
        assertNotNull(detail.ruleSnapshot());
        assertFalse(detail.ruleSnapshot().ruleDeleted());
        assertTrue(detail.ruleSnapshot().conditionSummary().contains("80.00°C"));

        var timeline = detail.timeline();
        assertFalse(timeline.isEmpty());

        // Verify chronological ordering
        for (int i = 1; i < timeline.size(); i++) {
            assertFalse(timeline.get(i).timestamp().isBefore(timeline.get(i - 1).timestamp()),
                    "Timeline must be ordered chronologically");
        }

        // Verify real categories exist: EVENT (incl out-of-order), RULE_EVALUATION, INCIDENT, NOTIFICATION, RESOLUTION
        var categories = timeline.stream().map(com.fleetops.dto.IncidentDtos.TimelineEntryResponse::category).toList();
        assertTrue(categories.contains("EVENT"));
        assertTrue(categories.contains("RULE_EVALUATION"));
        assertTrue(categories.contains("INCIDENT"));
        assertTrue(categories.contains("NOTIFICATION"));
        assertTrue(categories.contains("RESOLUTION"));

        // Verify delayed/out-of-order event metadata preserved
        var delayedEntry = timeline.stream()
                .filter(t -> "EVENT".equals(t.category()) && "tl-evt-2".equals(t.metadata().get("eventId")))
                .findFirst().orElseThrow();
        assertEquals(true, delayedEntry.metadata().get("outOfOrder"));
        assertTrue(String.valueOf(delayedEntry.metadata().get("reading")).contains("88.50"));

        // Verify ACK and Resolution actors & notes preserved
        var ackEntry = timeline.stream().filter(t -> "ACKNOWLEDGED".equals(t.status())).findFirst().orElseThrow();
        assertEquals("maya", ackEntry.actor());
        assertTrue(ackEntry.description().contains("Checking cooling loop"));

        var resEntry = timeline.stream().filter(t -> "RESOLVED".equals(t.status())).findFirst().orElseThrow();
        assertEquals("maya", resEntry.actor());
        assertTrue(resEntry.description().contains("Fan replaced"));

        // Verify history remains intact even if the original rule is deleted
        ruleService.delete(rule.id());
        var afterRuleDelete = incidentService.getDetail(inc.getId());
        assertTrue(afterRuleDelete.ruleSnapshot().ruleDeleted());
        assertEquals("TL Temp > 80C", afterRuleDelete.ruleSnapshot().ruleName());
        assertEquals(timeline.size(), afterRuleDelete.timeline().size());
    }

    @Test
    @DisplayName("Rule What-if Simulator evaluates all rule types with ZERO database side effects")
    void ruleSimulatorIsReadOnlyAndAccurate() {
        deviceService.create(new CreateDeviceRequest("DEVICE101", "Turbine", "TEMP_SENSOR", "Plant", "v3", 30, null));
        var tempRule = ruleService.create(new RuleRequest(
                "Sim Temp > 80C", null, RuleType.TEMPERATURE_THRESHOLD, Severity.CRITICAL, true,
                "DEVICE101", null, 80.0, ComparisonOperator.GT, null, null, null, 300));
        var disabledRule = ruleService.create(new RuleRequest(
                "Sim Disabled > 50C", null, RuleType.TEMPERATURE_THRESHOLD, Severity.HIGH, false,
                null, "TEMP_SENSOR", 50.0, ComparisonOperator.GT, null, null, null, 300));
        var offlineRule = ruleService.create(new RuleRequest(
                "Sim Offline >= 15s", null, RuleType.DEVICE_OFFLINE_DURATION, Severity.HIGH, true,
                null, null, 15.0, ComparisonOperator.GTE, null, null, null, 300));
        var eventRule = ruleService.create(new RuleRequest(
                "Sim Error Code", null, RuleType.EVENT_TYPE_MATCH, Severity.CRITICAL, true,
                null, null, null, null, "ERROR_CODE", "code", "E_OVERHEAT", 300));

        long eventsBefore = eventRepository.count();
        long incidentsBefore = incidentRepository.count();
        long evalsBefore = ruleEvaluationRepository.count();
        long notifsBefore = notificationLogRepository.count();
        long activityBefore = activityLogRepository.count();

        // 1. Temperature MATCH
        var matchRes = ruleService.getById(tempRule.id());
        var simMatch = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                matchRes.id(), "DEVICE101", null, "TEMPERATURE_READING", Instant.now(), null, Map.of("temperature", 95.0)));
        assertTrue(simMatch.matched());
        assertEquals("MATCH", simMatch.verdict());
        assertEquals("CREATE_INCIDENT", simMatch.expectedAction());
        assertEquals(Severity.CRITICAL, simMatch.expectedSeverity());
        assertTrue(simMatch.simulationOnly());

        // 2. Temperature NO MATCH
        var simNormal = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                tempRule.id(), "DEVICE101", null, "TEMPERATURE_READING", Instant.now(), null, Map.of("temperature", 40.0)));
        assertFalse(simNormal.matched());
        assertEquals("NO MATCH", simNormal.verdict());
        assertEquals("NO_ACTION", simNormal.expectedAction());

        // 3. Scope mismatch
        var simScope = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                tempRule.id(), "OTHER-DEVICE", "TEMP_SENSOR", "TEMPERATURE_READING", Instant.now(), null, Map.of("temperature", 120.0)));
        assertFalse(simScope.scopeMatched());
        assertEquals("SKIPPED_DEVICE_SCOPE", simScope.expectedAction());

        // 4. Disabled rule still explains what would happen if enabled
        var simDisabled = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                disabledRule.id(), "DEVICE101", "TEMP_SENSOR", "TEMPERATURE_READING", Instant.now(), null, Map.of("temperature", 65.0)));
        assertTrue(simDisabled.matched());
        assertFalse(simDisabled.ruleEnabled());
        assertEquals("WOULD_CREATE_INCIDENT_IF_ENABLED", simDisabled.expectedAction());

        // 5. Offline duration rule
        var simOffMatch = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                offlineRule.id(), "DEVICE101", null, "HEARTBEAT", Instant.now(), 40L, Map.of()));
        assertTrue(simOffMatch.matched());
        var simOffNo = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                offlineRule.id(), "DEVICE101", null, "HEARTBEAT", Instant.now(), 5L, Map.of()));
        assertFalse(simOffNo.matched());

        // 6. Event type + payload field match
        var simEvMatch = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                eventRule.id(), "DEVICE101", null, "ERROR_CODE", Instant.now(), null, Map.of("code", "E_OVERHEAT")));
        assertTrue(simEvMatch.matched());
        var simEvWrongVal = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                eventRule.id(), "DEVICE101", null, "ERROR_CODE", Instant.now(), null, Map.of("code", "E_MINOR")));
        assertFalse(simEvWrongVal.matched());

        // CRITICAL: Verify ZERO database side effects
        assertEquals(eventsBefore, eventRepository.count());
        assertEquals(incidentsBefore, incidentRepository.count());
        assertEquals(evalsBefore, ruleEvaluationRepository.count());
        assertEquals(notifsBefore, notificationLogRepository.count());
        assertEquals(activityBefore, activityLogRepository.count());
    }

    @Test
    @DisplayName("dedupWindowSeconds suppresses incident re-creation during post-resolution cooldown and resumes after expiry")
    void postResolutionCooldownSuppressesAndExpires() {
        deviceService.create(new CreateDeviceRequest("dev-cd", "Cooldown Device", "TEMP_SENSOR", null, null, 30, null));
        var rule = ruleService.create(new RuleRequest(
                "Cooldown Temp > 50C", null, RuleType.TEMPERATURE_THRESHOLD, Severity.HIGH, true,
                "dev-cd", null, 50.0, ComparisonOperator.GT, null, null, null, 300));

        // 1. First breach creates incident #1
        ingestionService.ingestSingle(new IngestEventRequest(
                "cd-1", "dev-cd", "TEMPERATURE_READING", "sim", Instant.now(), Map.of("temperature", 75.0)));
        processingService.processPendingBatch();
        assertEquals(1, incidentRepository.count());
        Incident first = incidentRepository.findAll().get(0);

        // 2. Resolve incident #1 -> cooldown window (300s) starts now
        incidentService.resolve(first.getId(), new IncidentActionRequest("ops", "Mitigated"));

        // 3. Repeat breach inside cooldown -> MUST suppress new incident & record INCIDENT_COOLDOWN_SUPPRESSED trace
        var evDuringCooldown = ingestionService.ingestSingle(new IngestEventRequest(
                "cd-2", "dev-cd", "TEMPERATURE_READING", "sim", Instant.now(), Map.of("temperature", 80.0)));
        processingService.processPendingBatch();
        assertEquals(1, incidentRepository.count(), "No new incident should be created during cooldown");
        var traces = ruleEvaluationRepository.findByEventId(evDuringCooldown.id());
        assertEquals(1, traces.size());
        assertEquals(RuleAction.INCIDENT_COOLDOWN_SUPPRESSED, traces.get(0).getActionTaken());
        assertTrue(traces.get(0).getReason().contains("cooldown"));

        // Simulate mode also warns about cooldown without DB writes
        var simCd = ruleEvaluationService.simulateRule(new com.fleetops.dto.RuleDtos.RuleSimulationRequest(
                rule.id(), "dev-cd", null, "TEMPERATURE_READING", Instant.now(), null, Map.of("temperature", 80.0)));
        assertEquals("WOULD_SUPPRESS_BY_COOLDOWN", simCd.expectedAction());

        // 4. Backdate resolvedAt past 300s cooldown -> next breach MUST open incident #2
        first = incidentRepository.findById(first.getId()).orElseThrow();
        first.setResolvedAt(Instant.now().minusSeconds(360));
        incidentRepository.saveAndFlush(first);

        ingestionService.ingestSingle(new IngestEventRequest(
                "cd-3", "dev-cd", "TEMPERATURE_READING", "sim", Instant.now(), Map.of("temperature", 82.0)));
        processingService.processPendingBatch();
        assertEquals(2, incidentRepository.count(), "New incident must be created after cooldown expires");
    }
}
