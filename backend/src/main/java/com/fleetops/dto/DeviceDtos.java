package com.fleetops.dto;

import com.fleetops.entity.Device;
import com.fleetops.entity.DeviceStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public class DeviceDtos {

    public record CreateDeviceRequest(
            @NotBlank(message = "deviceKey is required")
            @Size(max = 100, message = "deviceKey must be at most 100 characters")
            String deviceKey,

            @NotBlank(message = "name is required")
            @Size(max = 160, message = "name must be at most 160 characters")
            String name,

            @NotBlank(message = "deviceType is required")
            @Size(max = 80, message = "deviceType must be at most 80 characters")
            String deviceType,

            @Size(max = 160)
            String location,

            @Size(max = 60)
            String firmwareVersion,

            @Min(value = 5, message = "offlineThresholdSeconds must be >= 5")
            @Max(value = 86400, message = "offlineThresholdSeconds must be <= 86400")
            Integer offlineThresholdSeconds,

            String metadataJson
    ) {}

    public record UpdateDeviceRequest(
            @Size(max = 160)
            String name,

            @Size(max = 80)
            String deviceType,

            @Size(max = 160)
            String location,

            @Size(max = 60)
            String firmwareVersion,

            @Min(value = 5)
            @Max(value = 86400)
            Integer offlineThresholdSeconds,

            DeviceStatus status,
            String metadataJson
    ) {}

    public record DeviceResponse(
            Long id,
            String deviceKey,
            String name,
            String deviceType,
            String location,
            String firmwareVersion,
            DeviceStatus status,
            Instant lastSeenAt,
            Instant lastEventAt,
            Instant offlineSince,
            Double lastTemperature,
            int offlineThresholdSeconds,
            String metadataJson,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static DeviceResponse from(Device d) {
            return new DeviceResponse(
                    d.getId(),
                    d.getDeviceKey(),
                    d.getName(),
                    d.getDeviceType(),
                    d.getLocation(),
                    d.getFirmwareVersion(),
                    d.getStatus(),
                    d.getLastSeenAt(),
                    d.getLastEventAt(),
                    d.getOfflineSince(),
                    d.getLastTemperature(),
                    d.getOfflineThresholdSeconds(),
                    d.getMetadataJson(),
                    d.getCreatedAt(),
                    d.getUpdatedAt()
            );
        }
    }
}
