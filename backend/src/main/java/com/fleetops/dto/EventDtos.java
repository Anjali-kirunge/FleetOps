package com.fleetops.dto;

import com.fleetops.entity.DeviceEvent;
import com.fleetops.entity.ProcessingStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public class EventDtos {

    public record IngestEventRequest(
            @NotBlank(message = "eventId is required for idempotency")
            @Size(max = 128)
            String eventId,

            @NotBlank(message = "deviceKey is required")
            @Size(max = 100)
            String deviceKey,

            @NotBlank(message = "eventType is required")
            @Size(max = 80)
            String eventType,

            @NotBlank(message = "source is required")
            @Size(max = 120)
            String source,

            @NotNull(message = "timestamp is required (ISO-8601 UTC)")
            Instant timestamp,

            @NotNull(message = "payload is required")
            Map<String, Object> payload
    ) {}

    public record BatchIngestRequest(
            @NotEmpty(message = "events list cannot be empty")
            @Valid
            List<IngestEventRequest> events
    ) {}

    public record IngestEventResponse(
            String eventId,
            Long id,
            String deviceKey,
            ProcessingStatus processingStatus,
            boolean duplicate,
            boolean outOfOrder,
            String message,
            Instant receivedAt
    ) {}

    public record BatchIngestResponse(
            int total,
            int accepted,
            int duplicates,
            int rejected,
            List<IngestEventResponse> results,
            List<String> errors
    ) {}

    public record EventResponse(
            Long id,
            String eventId,
            Long deviceId,
            String deviceKey,
            String eventType,
            String source,
            Instant eventTimestamp,
            Instant receivedAt,
            String payloadJson,
            ProcessingStatus processingStatus,
            int retryCount,
            Instant nextRetryAt,
            String lastError,
            boolean outOfOrder,
            Instant processedAt,
            String workerId,
            Instant updatedAt
    ) {
        public static EventResponse from(DeviceEvent e) {
            return new EventResponse(
                    e.getId(),
                    e.getEventId(),
                    e.getDevice().getId(),
                    e.getDeviceKey(),
                    e.getEventType(),
                    e.getSource(),
                    e.getEventTimestamp(),
                    e.getReceivedAt(),
                    e.getPayloadJson(),
                    e.getProcessingStatus(),
                    e.getRetryCount(),
                    e.getNextRetryAt(),
                    e.getLastError(),
                    e.isOutOfOrder(),
                    e.getProcessedAt(),
                    e.getWorkerId(),
                    e.getUpdatedAt()
            );
        }
    }
}
