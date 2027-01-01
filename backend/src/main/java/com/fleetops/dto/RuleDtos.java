package com.fleetops.dto;

import com.fleetops.entity.ComparisonOperator;
import com.fleetops.entity.MonitoringRule;
import com.fleetops.entity.RuleType;
import com.fleetops.entity.Severity;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public class RuleDtos {

    public record RuleRequest(
            @NotBlank(message = "name is required")
            @Size(max = 160)
            String name,

            String description,

            @NotNull(message = "ruleType is required")
            RuleType ruleType,

            @NotNull(message = "severity is required")
            Severity severity,

            Boolean enabled,

            @Size(max = 100)
            String targetDeviceKey,

            @Size(max = 80)
            String targetDeviceType,

            Double thresholdValue,
            ComparisonOperator comparisonOperator,

            @Size(max = 80)
            String eventTypeMatch,

            @Size(max = 80)
            String payloadField,

            @Size(max = 255)
            String payloadExpectedValue,

            @Min(value = 0)
            Integer dedupWindowSeconds
    ) {}

    public record RuleResponse(
            Long id,
            String name,
            String description,
            RuleType ruleType,
            Severity severity,
            boolean enabled,
            String targetDeviceKey,
            String targetDeviceType,
            Double thresholdValue,
            ComparisonOperator comparisonOperator,
            String eventTypeMatch,
            String payloadField,
            String payloadExpectedValue,
            int dedupWindowSeconds,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static RuleResponse from(MonitoringRule r) {
            return new RuleResponse(
                    r.getId(),
                    r.getName(),
                    r.getDescription(),
                    r.getRuleType(),
                    r.getSeverity(),
                    r.isEnabled(),
                    r.getTargetDeviceKey(),
                    r.getTargetDeviceType(),
                    r.getThresholdValue(),
                    r.getComparisonOperator(),
                    r.getEventTypeMatch(),
                    r.getPayloadField(),
                    r.getPayloadExpectedValue(),
                    r.getDedupWindowSeconds(),
                    r.getCreatedAt(),
                    r.getUpdatedAt()
            );
        }
    }

    public record RuleSimulationRequest(
            @NotNull(message = "ruleId is required")
            Long ruleId,

            @NotBlank(message = "deviceKey is required")
            @Size(max = 100)
            String deviceKey,

            @Size(max = 80)
            String deviceType,

            @NotBlank(message = "eventType is required")
            @Size(max = 80)
            String eventType,

            Instant timestamp,

            @Min(value = 0, message = "offlineDurationSeconds must be >= 0")
            Long offlineDurationSeconds,

            @NotNull(message = "payload is required")
            java.util.Map<String, Object> payload
    ) {}

    public record RuleSimulationResponse(
            Long ruleId,
            String ruleName,
            RuleType ruleType,
            boolean ruleEnabled,
            boolean scopeMatched,
            boolean matched,
            String verdict,
            String reason,
            String conditionSummary,
            String actualValue,
            Severity expectedSeverity,
            String expectedAction,
            Long existingActiveIncidentId,
            boolean simulationOnly
    ) {}
}
