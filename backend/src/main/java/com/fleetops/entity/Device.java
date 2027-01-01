package com.fleetops.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "devices")
public class Device {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "device_key", nullable = false, unique = true, length = 100)
    private String deviceKey;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "device_type", nullable = false, length = 80)
    private String deviceType;

    @Column(name = "location", length = 160)
    private String location;

    @Column(name = "firmware_version", length = 60)
    private String firmwareVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private DeviceStatus status = DeviceStatus.UNKNOWN;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(name = "last_event_at")
    private Instant lastEventAt;

    @Column(name = "offline_since")
    private Instant offlineSince;

    @Column(name = "last_temperature")
    private Double lastTemperature;

    @Column(name = "offline_threshold_seconds", nullable = false)
    private int offlineThresholdSeconds = 45;

    @Column(name = "metadata_json", columnDefinition = "TEXT")
    private String metadataJson;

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
        if (this.status == null) {
            this.status = DeviceStatus.UNKNOWN;
        }
    }

    @PreUpdate
    public void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getDeviceKey() { return deviceKey; }
    public void setDeviceKey(String deviceKey) { this.deviceKey = deviceKey; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public String getFirmwareVersion() { return firmwareVersion; }
    public void setFirmwareVersion(String firmwareVersion) { this.firmwareVersion = firmwareVersion; }

    public DeviceStatus getStatus() { return status; }
    public void setStatus(DeviceStatus status) { this.status = status; }

    public Instant getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(Instant lastSeenAt) { this.lastSeenAt = lastSeenAt; }

    public Instant getLastEventAt() { return lastEventAt; }
    public void setLastEventAt(Instant lastEventAt) { this.lastEventAt = lastEventAt; }

    public Instant getOfflineSince() { return offlineSince; }
    public void setOfflineSince(Instant offlineSince) { this.offlineSince = offlineSince; }

    public Double getLastTemperature() { return lastTemperature; }
    public void setLastTemperature(Double lastTemperature) { this.lastTemperature = lastTemperature; }

    public int getOfflineThresholdSeconds() { return offlineThresholdSeconds; }
    public void setOfflineThresholdSeconds(int offlineThresholdSeconds) { this.offlineThresholdSeconds = offlineThresholdSeconds; }

    public String getMetadataJson() { return metadataJson; }
    public void setMetadataJson(String metadataJson) { this.metadataJson = metadataJson; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
