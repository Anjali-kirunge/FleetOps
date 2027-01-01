package com.fleetops.controller;

import com.fleetops.dto.IncidentDtos.*;
import com.fleetops.dto.OpsDtos.PageResponse;
import com.fleetops.entity.Incident;
import com.fleetops.entity.IncidentStatus;
import com.fleetops.entity.Severity;
import com.fleetops.service.IncidentService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/incidents")
public class IncidentController {

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    @GetMapping
    public PageResponse<IncidentResponse> list(@RequestParam(required = false) IncidentStatus status,
                                               @RequestParam(required = false) Severity severity,
                                               @RequestParam(required = false) String deviceKey,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "50") int size) {
        Page<Incident> result = incidentService.search(status, severity, deviceKey, page, size);
        return new PageResponse<>(
                result.getContent().stream().map(IncidentResponse::from).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @GetMapping("/{id}")
    public IncidentDetailResponse getDetail(@PathVariable Long id) {
        return incidentService.getDetail(id);
    }

    @GetMapping("/{id}/timeline")
    public java.util.List<TimelineEntryResponse> getTimeline(@PathVariable Long id) {
        return incidentService.getTimeline(id);
    }

    @PostMapping("/{id}/acknowledge")
    public IncidentResponse acknowledge(@PathVariable Long id,
                                        @RequestBody(required = false) IncidentActionRequest request) {
        return incidentService.acknowledge(id, request);
    }

    @PostMapping("/{id}/resolve")
    public IncidentResponse resolve(@PathVariable Long id,
                                    @RequestBody(required = false) IncidentActionRequest request) {
        return incidentService.resolve(id, request);
    }
}
