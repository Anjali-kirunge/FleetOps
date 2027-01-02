package com.fleetops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fleetops.dto.RuleDtos.RuleSimulationRequest;
import com.fleetops.dto.RuleDtos.RuleSimulationResponse;
import com.fleetops.entity.*;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.DeviceRepository;
import com.fleetops.repository.IncidentRepository;
import com.fleetops.repository.MonitoringRuleRepository;
import com.fleetops.repository.RuleEvaluationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Evaluates monitoring rules against device events and device offline durations.
 * Persists a RuleEvaluation trace row for every live decision so operators can always see
 * exactly WHY an incident was or was not created.
 *
 * Also provides read-only what-if simulation reusing the exact same rule matching logic
 * with zero database side effects.
 */
@Service
public class RuleEvaluationService {

    private static final Logger log = LoggerFactory.getLogger(RuleEvaluationService.class);

    private final MonitoringRuleRepository ruleRepository;
    private final RuleEvaluationRepository evaluationRepository;
    private final IncidentService incidentService;
    private final IncidentRepository incidentRepository;
    private final DeviceRepository deviceRepository;
    private final ObjectMapper objectMapper;

    public RuleEvaluationService(MonitoringRuleRepository ruleRepository,
                                 RuleEvaluationRepository evaluationRepository,
                                 IncidentService incidentService,
                                 IncidentRepository incidentRepository,
                                 DeviceRepository deviceRepository,
                                 ObjectMapper objectMapper) {
        this.ruleRepository = ruleRepository;
        this.evaluationRepository = evaluationRepository;
        this.incidentService = incidentService;
        this.incidentRepository = incidentRepository;
        this.deviceRepository = deviceRepository;
        this.objectMapper = objectMapper;
    }

    public record ConditionEvaluation(boolean matched, String reason, String conditionSummary, String actualValue) {}

    @Transactional
    public void evaluateEvent(DeviceEvent event, Device device) {
        List<MonitoringRule> allRules = ruleRepository.findAllByOrderByCreatedAtDesc();
        JsonNode payload;
        try {
            payload = objectMapper.readTree(event.getPayloadJson());
        } catch (Exception e) {
            payload = objectMapper.createObjectNode();
        }

        for (MonitoringRule rule : allRules) {
            if (!rule.isEnabled()) {
                saveTrace(event, device, rule, false, RuleAction.RULE_DISABLED,
                        "Rule is disabled; skipped evaluation.", null);
                continue;
            }
            if (!matchesScope(rule, device.getDeviceKey(), device.getDeviceType())) {
                saveTrace(event, device, rule, false, RuleAction.SKIPPED_DEVICE_FILTER,
                        "Device '" + device.getDeviceKey() + "' (" + device.getDeviceType() + ") does not match rule scope.", null);
                continue;
            }

            try {
                if (rule.getRuleType() == RuleType.DEVICE_OFFLINE_DURATION) {
                    saveTrace(event, device, rule, false, RuleAction.NOT_APPLICABLE,
                            "Offline duration rule is evaluated periodically by DeviceHealthScheduler, not per event.", null);
                    continue;
                }

                ConditionEvaluation eval = evaluateCondition(rule, event.getEventType(), payload, null);
                if (!eval.matched()) {
                    saveTrace(event, device, rule, false, RuleAction.NO_MATCH, eval.reason(), null);
                    continue;
                }

                if (rule.getRuleType() == RuleType.TEMPERATURE_THRESHOLD) {
                    Double temp = extractTemperature(payload);
                    double threshold = rule.getThresholdValue() != null ? rule.getThresholdValue() : 0.0;
                    ComparisonOperator op = rule.getComparisonOperator() != null ? rule.getComparisonOperator() : ComparisonOperator.GT;
                    String title = String.format("High temperature alert on %s (%.1f°C %s %.1f°C)",
                            device.getDeviceKey(), temp, symbol(op), threshold);
                    String desc = String.format("Rule '%s' matched event %s: temperature %.2f°C %s %.2f°C%s.",
                            rule.getName(), event.getEventId(), temp, symbol(op), threshold,
                            event.isOutOfOrder() ? " [OUT-OF-ORDER REPLAY]" : "");
                    IncidentService.IncidentUpsertResult res = incidentService.recordTrigger(
                            device, rule, event, title, desc,
                            String.format("Temp %.2f°C %s %.2f°C", temp, symbol(op), threshold));
                    RuleAction action = res.created()
                            ? RuleAction.INCIDENT_CREATED
                            : (res.suppressedByCooldown() ? RuleAction.INCIDENT_COOLDOWN_SUPPRESSED : RuleAction.INCIDENT_DEDUPLICATED);
                    String traceReason = res.created()
                            ? String.format("Matched %.2f°C %s %.2f°C -> Created incident #%d.", temp, symbol(op), threshold, res.incident().getId())
                            : (res.suppressedByCooldown()
                                    ? String.format("Matched %.2f°C %s %.2f°C -> Suppressed by post-resolution cooldown (%ds remaining of %ds dedupWindowSeconds since incident #%d resolved).",
                                    temp, symbol(op), threshold, res.cooldownRemainingSeconds(), rule.getDedupWindowSeconds(), res.incident().getId())
                                    : String.format("Matched %.2f°C %s %.2f°C -> Deduplicated into active incident #%d (trigger #%d).",
                                    temp, symbol(op), threshold, res.incident().getId(), res.incident().getTriggerCount()));
                    saveTrace(event, device, rule, true, action, traceReason, res.incident());
                } else if (rule.getRuleType() == RuleType.EVENT_TYPE_MATCH) {
                    String title = String.format("%s detected on %s", event.getEventType(), device.getDeviceKey());
                    String desc = String.format("Rule '%s' matched event %s of type '%s'%s.",
                            rule.getName(), event.getEventId(), event.getEventType(),
                            event.isOutOfOrder() ? " [OUT-OF-ORDER REPLAY]" : "");
                    IncidentService.IncidentUpsertResult res = incidentService.recordTrigger(
                            device, rule, event, title, desc,
                            "Event type matched: " + event.getEventType());
                    RuleAction action = res.created()
                            ? RuleAction.INCIDENT_CREATED
                            : (res.suppressedByCooldown() ? RuleAction.INCIDENT_COOLDOWN_SUPPRESSED : RuleAction.INCIDENT_DEDUPLICATED);
                    String traceReason = res.created()
                            ? String.format("Event type '%s' matched -> Created incident #%d.", event.getEventType(), res.incident().getId())
                            : (res.suppressedByCooldown()
                                    ? String.format("Event type '%s' matched -> Suppressed by post-resolution cooldown (%ds remaining of %ds dedupWindowSeconds since incident #%d resolved).",
                                    event.getEventType(), res.cooldownRemainingSeconds(), rule.getDedupWindowSeconds(), res.incident().getId())
                                    : String.format("Event type '%s' matched -> Deduplicated into active incident #%d (trigger #%d).",
                                    event.getEventType(), res.incident().getId(), res.incident().getTriggerCount()));
                    saveTrace(event, device, rule, true, action, traceReason, res.incident());
                }
            } catch (Exception ex) {
                log.error("Rule evaluation error rule={} event={}", rule.getName(), event.getEventId(), ex);
                saveTrace(event, device, rule, false, RuleAction.EVALUATION_ERROR,
                        "Rule evaluation error: " + ex.getMessage(), null);
            }
        }
    }

    @Transactional
    public void evaluateOfflineDuration(Device device, Instant now) {
        if (device.getStatus() != DeviceStatus.OFFLINE || device.getOfflineSince() == null) {
            return;
        }
        long offlineSeconds = Duration.between(device.getOfflineSince(), now).getSeconds();
        List<MonitoringRule> offlineRules = ruleRepository.findByRuleType(RuleType.DEVICE_OFFLINE_DURATION);

        for (MonitoringRule rule : offlineRules) {
            if (!rule.isEnabled() || !matchesScope(rule, device.getDeviceKey(), device.getDeviceType())) {
                continue;
            }
            ConditionEvaluation eval = evaluateCondition(rule, null, null, offlineSeconds);
            if (!eval.matched()) {
                continue;
            }
            double threshold = rule.getThresholdValue() != null ? rule.getThresholdValue() : 60.0;
            ComparisonOperator op = rule.getComparisonOperator() != null ? rule.getComparisonOperator() : ComparisonOperator.GTE;
            String title = String.format("Device %s offline for %ds (threshold %s %.0fs)",
                    device.getDeviceKey(), offlineSeconds, symbol(op), threshold);
            String desc = String.format("Rule '%s' detected device '%s' has been OFFLINE since %s (%ds elapsed).",
                    rule.getName(), device.getDeviceKey(), device.getOfflineSince(), offlineSeconds);
            IncidentService.IncidentUpsertResult res = incidentService.recordTrigger(
                    device, rule, null, title, desc,
                    String.format("Device offline %ds %s %.0fs", offlineSeconds, symbol(op), threshold));
            if (res.created()) {
                saveTrace(null, device, rule, true, RuleAction.INCIDENT_CREATED,
                        String.format("Offline duration %ds %s %.0fs -> Created incident #%d.",
                                offlineSeconds, symbol(op), threshold, res.incident().getId()),
                        res.incident());
            }
        }
    }

    /**
     * Pure read-only What-if rule simulation.
     * NEVER creates device events, incidents, evaluations, notifications, activity logs, or WebSocket pushes.
     */
    @Transactional(readOnly = true)
    public RuleSimulationResponse simulateRule(RuleSimulationRequest req) {
        MonitoringRule rule = ruleRepository.findById(req.ruleId())
                .orElseThrow(() -> new ResourceNotFoundException("Rule with id " + req.ruleId() + " not found"));

        String deviceKey = req.deviceKey().trim();
        String deviceType = req.deviceType();
        if (deviceType == null || deviceType.isBlank()) {
            deviceType = deviceRepository.findByDeviceKey(deviceKey)
                    .map(Device::getDeviceType)
                    .orElse(null);
        } else {
            deviceType = deviceType.trim();
        }

        JsonNode payload = objectMapper.valueToTree(req.payload());
        Long offlineDuration = req.offlineDurationSeconds();
        if (offlineDuration == null && payload != null && payload.has("offlineDurationSeconds") && payload.get("offlineDurationSeconds").isNumber()) {
            offlineDuration = payload.get("offlineDurationSeconds").asLong();
        }

        boolean scopeMatched = matchesScope(rule, deviceKey, deviceType);
        String conditionSummary = formatConditionSummary(rule);
        Optional<Incident> activeIncidentOpt = incidentRepository.findByActiveDedupKey(deviceKey + ":" + rule.getId());
        Long activeIncidentId = activeIncidentOpt.map(Incident::getId).orElse(null);

        if (!scopeMatched) {
            String reason = String.format(
                    "Device '%s' (type: %s) does not match rule scope (targetDeviceKey=%s, targetDeviceType=%s).",
                    deviceKey,
                    deviceType != null ? deviceType : "unspecified",
                    rule.getTargetDeviceKey() != null ? rule.getTargetDeviceKey() : "ANY",
                    rule.getTargetDeviceType() != null ? rule.getTargetDeviceType() : "ANY"
            );
            return new RuleSimulationResponse(
                    rule.getId(), rule.getName(), rule.getRuleType(), rule.isEnabled(),
                    false, false, "NO MATCH", reason, conditionSummary, "N/A (scope mismatch)",
                    rule.getSeverity(), "SKIPPED_DEVICE_SCOPE", activeIncidentId, true
            );
        }

        ConditionEvaluation eval = evaluateCondition(rule, req.eventType().trim().toUpperCase(), payload, offlineDuration);
        String verdict = eval.matched() ? "MATCH" : "NO MATCH";

        String reason = eval.reason();
        String expectedAction;
        if (!eval.matched()) {
            expectedAction = rule.isEnabled() ? "NO_ACTION" : "NO_ACTION (rule is disabled)";
        } else if (!rule.isEnabled()) {
            expectedAction = activeIncidentId != null
                    ? "WOULD_DEDUPLICATE_IF_ENABLED"
                    : "WOULD_CREATE_INCIDENT_IF_ENABLED";
            reason = reason + " Note: rule is currently DISABLED, so no live incident would be created until enabled.";
        } else if (activeIncidentId != null) {
            expectedAction = "DEDUPLICATE_INTO_EXISTING_INCIDENT";
            reason = reason + String.format(" Active incident #%d already exists for (%s, %s); event would attach to it instead of creating a duplicate.",
                    activeIncidentId, deviceKey, rule.getName());
        } else {
            // Check post-resolution cooldown (read-only)
            Optional<Device> devOpt = deviceRepository.findByDeviceKey(deviceKey);
            long cooldownRemaining = 0L;
            Long resolvedId = null;
            if (devOpt.isPresent() && rule.getDedupWindowSeconds() > 0) {
                Optional<Incident> lastRes = incidentRepository
                        .findTopByDeviceIdAndRuleIdAndStatusOrderByResolvedAtDesc(
                                devOpt.get().getId(), rule.getId(), IncidentStatus.RESOLVED);
                if (lastRes.isPresent() && lastRes.get().getResolvedAt() != null) {
                    Instant until = lastRes.get().getResolvedAt().plusSeconds(rule.getDedupWindowSeconds());
                    if (Instant.now().isBefore(until)) {
                        cooldownRemaining = Math.max(1L, Duration.between(Instant.now(), until).getSeconds());
                        resolvedId = lastRes.get().getId();
                    }
                }
            }
            if (cooldownRemaining > 0) {
                expectedAction = "WOULD_SUPPRESS_BY_COOLDOWN";
                reason = reason + String.format(" Incident #%d was recently resolved; post-resolution cooldown would suppress re-creation for %ds more.",
                        resolvedId, cooldownRemaining);
            } else {
                expectedAction = "CREATE_INCIDENT";
                reason = reason + String.format(" Would open a new %s incident and enqueue a notification.", rule.getSeverity());
            }
        }

        return new RuleSimulationResponse(
                rule.getId(),
                rule.getName(),
                rule.getRuleType(),
                rule.isEnabled(),
                true,
                eval.matched(),
                verdict,
                reason,
                eval.conditionSummary(),
                eval.actualValue(),
                rule.getSeverity(),
                expectedAction,
                activeIncidentId,
                true
        );
    }

    public ConditionEvaluation evaluateCondition(MonitoringRule rule, String eventType, JsonNode payload, Long offlineDurationSeconds) {
        String conditionSummary = formatConditionSummary(rule);

        if (rule.getRuleType() == RuleType.TEMPERATURE_THRESHOLD) {
            Double temp = extractTemperature(payload);
            if (temp == null) {
                return new ConditionEvaluation(false,
                        "Event payload does not contain a numeric 'temperature' or 'temp' field.",
                        conditionSummary, "missing");
            }
            double threshold = rule.getThresholdValue() != null ? rule.getThresholdValue() : 0.0;
            ComparisonOperator op = rule.getComparisonOperator() != null ? rule.getComparisonOperator() : ComparisonOperator.GT;
            boolean matched = compare(temp, threshold, op);
            String actualStr = String.format("%.2f°C", temp);
            String reason = matched
                    ? String.format("Temperature %.2f°C breached condition %s %.2f°C.", temp, symbol(op), threshold)
                    : String.format("Temperature %.2f°C did not breach condition %s %.2f°C.", temp, symbol(op), threshold);
            return new ConditionEvaluation(matched, reason, conditionSummary, actualStr);
        }

        if (rule.getRuleType() == RuleType.DEVICE_OFFLINE_DURATION) {
            if (offlineDurationSeconds == null) {
                return new ConditionEvaluation(false,
                        "Provide offlineDurationSeconds to simulate a DEVICE_OFFLINE_DURATION rule.",
                        conditionSummary, "not provided");
            }
            double threshold = rule.getThresholdValue() != null ? rule.getThresholdValue() : 60.0;
            ComparisonOperator op = rule.getComparisonOperator() != null ? rule.getComparisonOperator() : ComparisonOperator.GTE;
            boolean matched = compare(offlineDurationSeconds, threshold, op);
            String actualStr = offlineDurationSeconds + "s offline";
            String reason = matched
                    ? String.format("Offline duration %ds breached condition %s %.0fs.", offlineDurationSeconds, symbol(op), threshold)
                    : String.format("Offline duration %ds did not breach condition %s %.0fs.", offlineDurationSeconds, symbol(op), threshold);
            return new ConditionEvaluation(matched, reason, conditionSummary, actualStr);
        }

        // EVENT_TYPE_MATCH
        String expectedType = rule.getEventTypeMatch();
        String actualType = eventType != null ? eventType : "";
        if (expectedType == null || !expectedType.equalsIgnoreCase(actualType)) {
            return new ConditionEvaluation(false,
                    String.format("Event type '%s' did not match expected '%s'.", actualType, expectedType),
                    conditionSummary, "eventType=" + actualType);
        }
        if (rule.getPayloadField() != null && !rule.getPayloadField().isBlank()) {
            JsonNode fieldNode = payload != null ? payload.get(rule.getPayloadField()) : null;
            String actualVal = (fieldNode == null || fieldNode.isNull()) ? null : fieldNode.asText();
            String expectedVal = rule.getPayloadExpectedValue();
            if (actualVal == null) {
                return new ConditionEvaluation(false,
                        String.format("Event type '%s' matched, but payload field '%s' was missing.", actualType, rule.getPayloadField()),
                        conditionSummary, String.format("eventType=%s, %s=missing", actualType, rule.getPayloadField()));
            }
            if (expectedVal != null && !expectedVal.isBlank() && !expectedVal.equalsIgnoreCase(actualVal)) {
                return new ConditionEvaluation(false,
                        String.format("Event type '%s' matched, but payload.%s='%s' did not equal expected '%s'.",
                                actualType, rule.getPayloadField(), actualVal, expectedVal),
                        conditionSummary, String.format("eventType=%s, %s=%s", actualType, rule.getPayloadField(), actualVal));
            }
            return new ConditionEvaluation(true,
                    String.format("Event type '%s' and payload.%s='%s' matched rule condition.", actualType, rule.getPayloadField(), actualVal),
                    conditionSummary, String.format("eventType=%s, %s=%s", actualType, rule.getPayloadField(), actualVal));
        }

        return new ConditionEvaluation(true,
                String.format("Event type '%s' matched expected '%s'.", actualType, expectedType),
                conditionSummary, "eventType=" + actualType);
    }

    public static String formatConditionSummary(MonitoringRule rule) {
        if (rule == null) return "Rule unavailable";
        if (rule.getRuleType() == RuleType.TEMPERATURE_THRESHOLD) {
            ComparisonOperator op = rule.getComparisonOperator() != null ? rule.getComparisonOperator() : ComparisonOperator.GT;
            return String.format("temperature %s %.2f°C", symbol(op), rule.getThresholdValue() != null ? rule.getThresholdValue() : 0.0);
        }
        if (rule.getRuleType() == RuleType.DEVICE_OFFLINE_DURATION) {
            ComparisonOperator op = rule.getComparisonOperator() != null ? rule.getComparisonOperator() : ComparisonOperator.GTE;
            return String.format("offlineDuration %s %.0fs", symbol(op), rule.getThresholdValue() != null ? rule.getThresholdValue() : 60.0);
        }
        String base = "eventType == " + rule.getEventTypeMatch();
        if (rule.getPayloadField() != null && !rule.getPayloadField().isBlank()) {
            base += " && payload." + rule.getPayloadField()
                    + (rule.getPayloadExpectedValue() != null && !rule.getPayloadExpectedValue().isBlank()
                    ? " == \"" + rule.getPayloadExpectedValue() + "\""
                    : " exists");
        }
        return base;
    }

    private void saveTrace(DeviceEvent event, Device device, MonitoringRule rule, boolean matched,
                           RuleAction action, String reason, Incident incident) {
        RuleEvaluation trace = new RuleEvaluation();
        trace.setEvent(event);
        trace.setDevice(device);
        trace.setRule(rule);
        trace.setRuleName(rule.getName());
        trace.setMatched(matched);
        trace.setActionTaken(action);
        trace.setReason(reason);
        trace.setIncident(incident);
        evaluationRepository.save(trace);
    }

    private boolean matchesScope(MonitoringRule rule, String deviceKey, String deviceType) {
        if (rule.getTargetDeviceKey() != null && !rule.getTargetDeviceKey().isBlank()
                && !rule.getTargetDeviceKey().equalsIgnoreCase(deviceKey)) {
            return false;
        }
        if (rule.getTargetDeviceType() != null && !rule.getTargetDeviceType().isBlank()
                && (deviceType == null || !rule.getTargetDeviceType().equalsIgnoreCase(deviceType))) {
            return false;
        }
        return true;
    }

    public static Double extractTemperature(JsonNode payload) {
        if (payload == null) return null;
        for (String field : new String[]{"temperature", "temp", "tempC", "temperature_c"}) {
            JsonNode node = payload.get(field);
            if (node != null && node.isNumber()) {
                return node.asDouble();
            }
            if (node != null && node.isTextual()) {
                try {
                    return Double.parseDouble(node.asText().trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        return null;
    }

    private boolean compare(double actual, double threshold, ComparisonOperator op) {
        return switch (op) {
            case GT -> actual > threshold;
            case GTE -> actual >= threshold;
            case LT -> actual < threshold;
            case LTE -> actual <= threshold;
            case EQ -> Math.abs(actual - threshold) < 1e-6;
        };
    }

    public static String symbol(ComparisonOperator op) {
        return switch (op) {
            case GT -> ">";
            case GTE -> ">=";
            case LT -> "<";
            case LTE -> "<=";
            case EQ -> "==";
        };
    }
}
