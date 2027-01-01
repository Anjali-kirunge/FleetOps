package com.fleetops.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "rule_evaluations")
public class RuleEvaluation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "event_id")
    private DeviceEvent event;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "device_id", nullable = false)
    private Device device;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rule_id")
    private MonitoringRule rule;

    @Column(name = "rule_name", nullable = false, length = 160)
    private String ruleName;

    @Column(name = "matched", nullable = false)
    private boolean matched;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_taken", nullable = false, length = 40)
    private RuleAction actionTaken;

    @Column(name = "reason", nullable = false, columnDefinition = "TEXT")
    private String reason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "incident_id")
    private Incident incident;

    @Column(name = "evaluated_at", nullable = false)
    private Instant evaluatedAt;

    @PrePersist
    public void onCreate() {
        if (this.evaluatedAt == null) this.evaluatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public DeviceEvent getEvent() { return event; }
    public void setEvent(DeviceEvent event) { this.event = event; }

    public Device getDevice() { return device; }
    public void setDevice(Device device) { this.device = device; }

    public MonitoringRule getRule() { return rule; }
    public void setRule(MonitoringRule rule) { this.rule = rule; }

    public String getRuleName() { return ruleName; }
    public void setRuleName(String ruleName) { this.ruleName = ruleName; }

    public boolean isMatched() { return matched; }
    public void setMatched(boolean matched) { this.matched = matched; }

    public RuleAction getActionTaken() { return actionTaken; }
    public void setActionTaken(RuleAction actionTaken) { this.actionTaken = actionTaken; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public Incident getIncident() { return incident; }
    public void setIncident(Incident incident) { this.incident = incident; }

    public Instant getEvaluatedAt() { return evaluatedAt; }
    public void setEvaluatedAt(Instant evaluatedAt) { this.evaluatedAt = evaluatedAt; }
}
