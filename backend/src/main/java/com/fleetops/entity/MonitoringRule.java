package com.fleetops.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "monitoring_rules")
public class MonitoringRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, unique = true, length = 160)
    private String name;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "rule_type", nullable = false, length = 40)
    private RuleType ruleType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 20)
    private Severity severity = Severity.MEDIUM;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "target_device_key", length = 100)
    private String targetDeviceKey;

    @Column(name = "target_device_type", length = 80)
    private String targetDeviceType;

    @Column(name = "threshold_value")
    private Double thresholdValue;

    @Enumerated(EnumType.STRING)
    @Column(name = "comparison_operator", length = 10)
    private ComparisonOperator comparisonOperator;

    @Column(name = "event_type_match", length = 80)
    private String eventTypeMatch;

    @Column(name = "payload_field", length = 80)
    private String payloadField;

    @Column(name = "payload_expected_value", length = 255)
    private String payloadExpectedValue;

    @Column(name = "dedup_window_seconds", nullable = false)
    private int dedupWindowSeconds = 300;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    public void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public RuleType getRuleType() { return ruleType; }
    public void setRuleType(RuleType ruleType) { this.ruleType = ruleType; }

    public Severity getSeverity() { return severity; }
    public void setSeverity(Severity severity) { this.severity = severity; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getTargetDeviceKey() { return targetDeviceKey; }
    public void setTargetDeviceKey(String targetDeviceKey) { this.targetDeviceKey = targetDeviceKey; }

    public String getTargetDeviceType() { return targetDeviceType; }
    public void setTargetDeviceType(String targetDeviceType) { this.targetDeviceType = targetDeviceType; }

    public Double getThresholdValue() { return thresholdValue; }
    public void setThresholdValue(Double thresholdValue) { this.thresholdValue = thresholdValue; }

    public ComparisonOperator getComparisonOperator() { return comparisonOperator; }
    public void setComparisonOperator(ComparisonOperator comparisonOperator) { this.comparisonOperator = comparisonOperator; }

    public String getEventTypeMatch() { return eventTypeMatch; }
    public void setEventTypeMatch(String eventTypeMatch) { this.eventTypeMatch = eventTypeMatch; }

    public String getPayloadField() { return payloadField; }
    public void setPayloadField(String payloadField) { this.payloadField = payloadField; }

    public String getPayloadExpectedValue() { return payloadExpectedValue; }
    public void setPayloadExpectedValue(String payloadExpectedValue) { this.payloadExpectedValue = payloadExpectedValue; }

    public int getDedupWindowSeconds() { return dedupWindowSeconds; }
    public void setDedupWindowSeconds(int dedupWindowSeconds) { this.dedupWindowSeconds = dedupWindowSeconds; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
