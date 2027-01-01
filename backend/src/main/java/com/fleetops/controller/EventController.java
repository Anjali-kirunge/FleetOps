package com.fleetops.controller;

import com.fleetops.dto.EventDtos.*;
import com.fleetops.dto.IncidentDtos.RuleEvaluationResponse;
import com.fleetops.dto.OpsDtos.PageResponse;
import com.fleetops.entity.DeviceEvent;
import com.fleetops.entity.ProcessingStatus;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.DeviceEventRepository;
import com.fleetops.repository.RuleEvaluationRepository;
import com.fleetops.service.EventIngestionService;
import com.fleetops.service.EventProcessingService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventIngestionService ingestionService;
    private final EventProcessingService processingService;
    private final DeviceEventRepository eventRepository;
    private final RuleEvaluationRepository ruleEvaluationRepository;

    public EventController(EventIngestionService ingestionService,
                           EventProcessingService processingService,
                           DeviceEventRepository eventRepository,
                           RuleEvaluationRepository ruleEvaluationRepository) {
        this.ingestionService = ingestionService;
        this.processingService = processingService;
        this.eventRepository = eventRepository;
        this.ruleEvaluationRepository = ruleEvaluationRepository;
    }

    @PostMapping
    public ResponseEntity<IngestEventResponse> ingest(@Valid @RequestBody IngestEventRequest request) {
        IngestEventResponse response = ingestionService.ingestSingle(request);
        HttpStatus status = response.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/batch")
    public ResponseEntity<BatchIngestResponse> ingestBatch(@Valid @RequestBody BatchIngestRequest request) {
        BatchIngestResponse response = ingestionService.ingestBatch(request);
        HttpStatus status = (response.accepted() > 0) ? HttpStatus.ACCEPTED : HttpStatus.OK;
        if (response.accepted() == 0 && response.duplicates() == 0 && response.rejected() > 0) {
            status = HttpStatus.TOO_MANY_REQUESTS;
        }
        return ResponseEntity.status(status).body(response);
    }

    @GetMapping
    public PageResponse<EventResponse> list(@RequestParam(required = false) String deviceKey,
                                            @RequestParam(required = false) String eventType,
                                            @RequestParam(required = false) ProcessingStatus status,
                                            @RequestParam(required = false) Boolean outOfOrder,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "50") int size) {
        String key = (deviceKey == null || deviceKey.isBlank()) ? null : deviceKey.trim();
        String type = (eventType == null || eventType.isBlank()) ? null : eventType.trim().toUpperCase();
        Page<DeviceEvent> result = eventRepository.search(key, type, status, outOfOrder,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 200))));
        return new PageResponse<>(
                result.getContent().stream().map(EventResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @GetMapping("/{id}")
    public EventResponse getById(@PathVariable Long id) {
        DeviceEvent event = eventRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Event with id " + id + " not found"));
        return EventResponse.from(event);
    }

    @GetMapping("/{id}/evaluations")
    public List<RuleEvaluationResponse> getEvaluations(@PathVariable Long id) {
        if (!eventRepository.existsById(id)) {
            throw new ResourceNotFoundException("Event with id " + id + " not found");
        }
        return ruleEvaluationRepository.findByEventId(id).stream()
                .map(RuleEvaluationResponse::from)
                .toList();
    }

    @GetMapping("/failed")
    public List<EventResponse> listFailed(@RequestParam(defaultValue = "100") int limit) {
        return eventRepository.findByProcessingStatusInOrderByUpdatedAtDesc(
                        List.of(ProcessingStatus.FAILED, ProcessingStatus.DEAD_LETTER),
                        PageRequest.of(0, Math.max(1, Math.min(limit, 200))))
                .stream().map(EventResponse::from).toList();
    }

    @PostMapping("/{id}/retry")
    public EventResponse retry(@PathVariable Long id) {
        return processingService.retrySingleEvent(id);
    }

    @PostMapping("/retry-all-failed")
    public Map<String, Object> retryAllFailed() {
        int count = processingService.retryAllFailed();
        return Map.of("requeued", count);
    }
}
