package com.fleetops.controller;

import com.fleetops.dto.RuleDtos.RuleRequest;
import com.fleetops.dto.RuleDtos.RuleResponse;
import com.fleetops.dto.RuleDtos.RuleSimulationRequest;
import com.fleetops.dto.RuleDtos.RuleSimulationResponse;
import com.fleetops.service.RuleEvaluationService;
import com.fleetops.service.RuleService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/rules")
public class RuleController {

    private final RuleService ruleService;
    private final RuleEvaluationService ruleEvaluationService;

    public RuleController(RuleService ruleService, RuleEvaluationService ruleEvaluationService) {
        this.ruleService = ruleService;
        this.ruleEvaluationService = ruleEvaluationService;
    }

    @GetMapping
    public List<RuleResponse> list() {
        return ruleService.listAll();
    }

    @GetMapping("/{id}")
    public RuleResponse getById(@PathVariable Long id) {
        return ruleService.getById(id);
    }

    @PostMapping
    public ResponseEntity<RuleResponse> create(@Valid @RequestBody RuleRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ruleService.create(request));
    }

    @PutMapping("/{id}")
    public RuleResponse update(@PathVariable Long id, @Valid @RequestBody RuleRequest request) {
        return ruleService.update(id, request);
    }

    @PatchMapping("/{id}/toggle")
    public RuleResponse toggle(@PathVariable Long id, @RequestBody Map<String, Boolean> body) {
        boolean enabled = body.getOrDefault("enabled", true);
        return ruleService.toggle(id, enabled);
    }

    @PostMapping("/simulate")
    public RuleSimulationResponse simulate(@Valid @RequestBody RuleSimulationRequest request) {
        return ruleEvaluationService.simulateRule(request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        ruleService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
