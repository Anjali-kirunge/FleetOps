package com.fleetops.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "incident_events", uniqueConstraints = {
        @UniqueConstraint(name = "uk_incident_events_pair", columnNames = {"incident_id", "event_id"})
})
public class IncidentEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "incident_id", nullable = false)
    private Incident incident;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private DeviceEvent event;

    @Column(name = "association_reason", nullable = false, length = 255)
    private String associationReason;

    @Column(name = "associated_at", nullable = false)
    private Instant associatedAt;

    @PrePersist
    public void onCreate() {
        if (this.associatedAt == null) this.associatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Incident getIncident() { return incident; }
    public void setIncident(Incident incident) { this.incident = incident; }

    public DeviceEvent getEvent() { return event; }
    public void setEvent(DeviceEvent event) { this.event = event; }

    public String getAssociationReason() { return associationReason; }
    public void setAssociationReason(String associationReason) { this.associationReason = associationReason; }

    public Instant getAssociatedAt() { return associatedAt; }
    public void setAssociatedAt(Instant associatedAt) { this.associatedAt = associatedAt; }
}
