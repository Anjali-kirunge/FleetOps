package com.fleetops.controller;

import com.fleetops.dto.DeviceDtos.CreateDeviceRequest;
import com.fleetops.dto.DeviceDtos.DeviceResponse;
import com.fleetops.dto.DeviceDtos.UpdateDeviceRequest;
import com.fleetops.dto.EventDtos.EventResponse;
import com.fleetops.dto.IncidentDtos.IncidentResponse;
import com.fleetops.dto.IncidentDtos.RuleEvaluationResponse;
import com.fleetops.entity.DeviceStatus;
import com.fleetops.repository.DeviceEventRepository;
import com.fleetops.repository.RuleEvaluationRepository;
import com.fleetops.service.DeviceService;
import com.fleetops.service.IncidentService;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {

    private final DeviceService deviceService;
    private final DeviceEventRepository eventRepository;
    private final IncidentService incidentService;
    private final RuleEvaluationRepository ruleEvaluationRepository;

    public DeviceController(DeviceService deviceService,
                            DeviceEventRepository eventRepository,
                            IncidentService incidentService,
                            RuleEvaluationRepository ruleEvaluationRepository) {
        this.deviceService = deviceService;
        this.eventRepository = eventRepository;
        this.incidentService = incidentService;
        this.ruleEvaluationRepository = ruleEvaluationRepository;
    }

    @GetMapping
    public List<DeviceResponse> list(@RequestParam(required = false) DeviceStatus status,
                                     @RequestParam(required = false) String q) {
        return deviceService.listAll(status, q);
    }

    @GetMapping("/{id}")
    public DeviceResponse getById(@PathVariable Long id) {
        return deviceService.getById(id);
    }

    @GetMapping("/key/{deviceKey}")
    public DeviceResponse getByKey(@PathVariable String deviceKey) {
        return deviceService.getByKey(deviceKey);
    }

    @GetMapping("/{id}/overview")
    public Map<String, Object> getOverview(@PathVariable Long id) {
        DeviceResponse device = deviceService.getById(id);
        List<EventResponse> events = eventRepository.findByDeviceKeyOrderByEventTimestampDesc(
                device.deviceKey(), PageRequest.of(0, 30)).stream().map(EventResponse::from).toList();
        List<IncidentResponse> incidents = incidentService.getByDeviceKey(device.deviceKey(), 20);
        List<RuleEvaluationResponse> evaluations = ruleEvaluationRepository.findByDeviceKey(
                device.deviceKey(), PageRequest.of(0, 30)).stream().map(RuleEvaluationResponse::from).toList();
        return Map.of(
                "device", device,
                "events", events,
                "incidents", incidents,
                "evaluations", evaluations
        );
    }

    @PostMapping
    public ResponseEntity<DeviceResponse> create(@Valid @RequestBody CreateDeviceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(deviceService.create(request));
    }

    @PutMapping("/{id}")
    public DeviceResponse update(@PathVariable Long id, @Valid @RequestBody UpdateDeviceRequest request) {
        return deviceService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        deviceService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
