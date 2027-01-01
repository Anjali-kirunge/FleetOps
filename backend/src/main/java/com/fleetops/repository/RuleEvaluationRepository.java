package com.fleetops.repository;

import com.fleetops.entity.RuleEvaluation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RuleEvaluationRepository extends JpaRepository<RuleEvaluation, Long> {

    @Query("SELECT r FROM RuleEvaluation r JOIN FETCH r.device d LEFT JOIN FETCH r.event e WHERE e.id = :eventId ORDER BY r.evaluatedAt ASC, r.id ASC")
    List<RuleEvaluation> findByEventId(@Param("eventId") Long eventId);

    @Query("SELECT r FROM RuleEvaluation r JOIN FETCH r.device d LEFT JOIN FETCH r.event e WHERE r.incident.id = :incidentId ORDER BY r.evaluatedAt DESC, r.id DESC")
    List<RuleEvaluation> findByIncidentId(@Param("incidentId") Long incidentId, Pageable pageable);

    @Query("SELECT r FROM RuleEvaluation r JOIN FETCH r.device d LEFT JOIN FETCH r.event e WHERE d.deviceKey = :deviceKey ORDER BY r.evaluatedAt DESC, r.id DESC")
    List<RuleEvaluation> findByDeviceKey(@Param("deviceKey") String deviceKey, Pageable pageable);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE RuleEvaluation r SET r.rule = NULL WHERE r.rule.id = :ruleId")
    int detachRule(@Param("ruleId") Long ruleId);

    @Query("SELECT r FROM RuleEvaluation r JOIN FETCH r.device d LEFT JOIN FETCH r.event e ORDER BY r.evaluatedAt DESC, r.id DESC")
    List<RuleEvaluation> findRecent(Pageable pageable);
}
