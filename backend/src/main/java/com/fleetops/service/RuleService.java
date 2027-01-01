package com.fleetops.service;

import com.fleetops.dto.RuleDtos.RuleRequest;
import com.fleetops.dto.RuleDtos.RuleResponse;
import com.fleetops.entity.ComparisonOperator;
import com.fleetops.entity.MonitoringRule;
import com.fleetops.entity.RuleType;
import com.fleetops.exception.BadRequestException;
import com.fleetops.exception.ConflictException;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.IncidentRepository;
import com.fleetops.repository.MonitoringRuleRepository;
import com.fleetops.repository.RuleEvaluationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class RuleService {

    private static final Logger log = LoggerFactory.getLogger(RuleService.class);

    private final MonitoringRuleRepository ruleRepository;
    private final IncidentRepository incidentRepository;
    private final RuleEvaluationRepository ruleEvaluationRepository;
    private final ActivityLogService activityLogService;

    public RuleService(MonitoringRuleRepository ruleRepository,
                       IncidentRepository incidentRepository,
                       RuleEvaluationRepository ruleEvaluationRepository,
                       ActivityLogService activityLogService) {
        this.ruleRepository = ruleRepository;
        this.incidentRepository = incidentRepository;
        this.ruleEvaluationRepository = ruleEvaluationRepository;
        this.activityLogService = activityLogService;
    }

    @Transactional
    public RuleResponse create(RuleRequest req) {
        validateRule(req);
        if (ruleRepository.existsByName(req.name().trim())) {
            throw new ConflictException("Monitoring rule '" + req.name() + "' already exists");
        }
        MonitoringRule rule = new MonitoringRule();
        applyRequest(rule, req);
        MonitoringRule saved = ruleRepository.save(rule);
        log.info("Created monitoring rule id={} name={} type={}", saved.getId(), saved.getName(), saved.getRuleType());
        activityLogService.record("RULE", String.valueOf(saved.getId()), "RULE_CREATED", "OPERATOR",
                "Created rule '" + saved.getName() + "' (" + saved.getRuleType() + ", " + saved.getSeverity() + ")", null);
        return RuleResponse.from(saved);
    }

    @Transactional
    public RuleResponse update(Long id, RuleRequest req) {
        validateRule(req);
        if (ruleRepository.existsByNameAndIdNot(req.name().trim(), id)) {
            throw new ConflictException("Another rule named '" + req.name() + "' already exists");
        }
        MonitoringRule rule = findEntity(id);
        applyRequest(rule, req);
        MonitoringRule saved = ruleRepository.save(rule);
        activityLogService.record("RULE", String.valueOf(saved.getId()), "RULE_UPDATED", "OPERATOR",
                "Updated rule '" + saved.getName() + "'", null);
        return RuleResponse.from(saved);
    }

    @Transactional
    public RuleResponse toggle(Long id, boolean enabled) {
        MonitoringRule rule = findEntity(id);
        rule.setEnabled(enabled);
        MonitoringRule saved = ruleRepository.save(rule);
        activityLogService.record("RULE", String.valueOf(saved.getId()),
                enabled ? "RULE_ENABLED" : "RULE_DISABLED", "OPERATOR",
                (enabled ? "Enabled" : "Disabled") + " rule '" + saved.getName() + "'", null);
        return RuleResponse.from(saved);
    }

    @Transactional
    public void delete(Long id) {
        MonitoringRule rule = findEntity(id);
        String name = rule.getName();
        // Detach rule FK from historical incidents & evaluations so investigation timelines stay intact
        incidentRepository.detachRule(id);
        ruleEvaluationRepository.detachRule(id);
        ruleRepository.delete(rule);
        activityLogService.record("RULE", String.valueOf(id), "RULE_DELETED", "OPERATOR",
                "Deleted rule '" + name + "' (historical incidents & timelines preserved)", null);
    }

    @Transactional(readOnly = true)
    public List<RuleResponse> listAll() {
        return ruleRepository.findAllByOrderByCreatedAtDesc().stream().map(RuleResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public RuleResponse getById(Long id) {
        return RuleResponse.from(findEntity(id));
    }

    @Transactional(readOnly = true)
    public MonitoringRule findEntity(Long id) {
        return ruleRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Rule with id " + id + " not found"));
    }

    private void validateRule(RuleRequest req) {
        if (req.ruleType() == RuleType.TEMPERATURE_THRESHOLD) {
            if (req.thresholdValue() == null) {
                throw new BadRequestException("thresholdValue is required for TEMPERATURE_THRESHOLD rules");
            }
        } else if (req.ruleType() == RuleType.DEVICE_OFFLINE_DURATION) {
            if (req.thresholdValue() == null || req.thresholdValue() <= 0) {
                throw new BadRequestException("thresholdValue (offline seconds > 0) is required for DEVICE_OFFLINE_DURATION rules");
            }
        } else if (req.ruleType() == RuleType.EVENT_TYPE_MATCH) {
            if (req.eventTypeMatch() == null || req.eventTypeMatch().isBlank()) {
                throw new BadRequestException("eventTypeMatch is required for EVENT_TYPE_MATCH rules");
            }
        }
    }

    private void applyRequest(MonitoringRule rule, RuleRequest req) {
        rule.setName(req.name().trim());
        rule.setDescription(req.description());
        rule.setRuleType(req.ruleType());
        rule.setSeverity(req.severity());
        if (req.enabled() != null) rule.setEnabled(req.enabled());
        rule.setTargetDeviceKey(blankToNull(req.targetDeviceKey()));
        rule.setTargetDeviceType(blankToNull(req.targetDeviceType()));
        rule.setThresholdValue(req.thresholdValue());
        rule.setComparisonOperator(req.comparisonOperator() != null
                ? req.comparisonOperator()
                : (req.ruleType() == RuleType.EVENT_TYPE_MATCH ? null : ComparisonOperator.GT));
        rule.setEventTypeMatch(blankToNull(req.eventTypeMatch()));
        rule.setPayloadField(blankToNull(req.payloadField()));
        rule.setPayloadExpectedValue(blankToNull(req.payloadExpectedValue()));
        rule.setDedupWindowSeconds(req.dedupWindowSeconds() != null ? req.dedupWindowSeconds() : 300);
    }

    private String blankToNull(String v) {
        return (v == null || v.isBlank()) ? null : v.trim();
    }
}
