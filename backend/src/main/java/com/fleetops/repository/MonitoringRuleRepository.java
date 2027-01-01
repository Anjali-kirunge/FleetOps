package com.fleetops.repository;

import com.fleetops.entity.MonitoringRule;
import com.fleetops.entity.RuleType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MonitoringRuleRepository extends JpaRepository<MonitoringRule, Long> {
    boolean existsByName(String name);
    boolean existsByNameAndIdNot(String name, Long id);
    List<MonitoringRule> findAllByOrderByCreatedAtDesc();
    List<MonitoringRule> findByEnabledTrue();
    List<MonitoringRule> findByRuleType(RuleType ruleType);
    long countByEnabledTrue();
}
