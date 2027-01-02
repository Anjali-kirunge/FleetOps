package com.fleetops.repository;

import com.fleetops.entity.Incident;
import com.fleetops.entity.IncidentStatus;
import com.fleetops.entity.Severity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

    Optional<Incident> findByActiveDedupKey(String activeDedupKey);

    Optional<Incident> findTopByDeviceIdAndRuleIdAndStatusOrderByResolvedAtDesc(
            Long deviceId, Long ruleId, IncidentStatus status);

    long countByStatus(IncidentStatus status);
    long countByStatusIn(Collection<IncidentStatus> statuses);
    long countByStatusInAndSeverity(Collection<IncidentStatus> statuses, Severity severity);

    @Query("""
            SELECT i FROM Incident i JOIN FETCH i.device d
            WHERE (:status IS NULL OR i.status = :status)
              AND (:severity IS NULL OR i.severity = :severity)
              AND (:deviceKey IS NULL OR d.deviceKey = :deviceKey)
            ORDER BY
              CASE i.status WHEN 'OPEN' THEN 0 WHEN 'ACKNOWLEDGED' THEN 1 ELSE 2 END,
              CASE i.severity WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,
              i.lastTriggeredAt DESC
            """)
    Page<Incident> search(
            @Param("status") IncidentStatus status,
            @Param("severity") Severity severity,
            @Param("deviceKey") String deviceKey,
            Pageable pageable);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Incident i SET i.rule = NULL WHERE i.rule.id = :ruleId")
    int detachRule(@Param("ruleId") Long ruleId);

    @Query("SELECT i FROM Incident i JOIN FETCH i.device d WHERE i.id = :id")
    Optional<Incident> findByIdWithDevice(@Param("id") Long id);

    @Query("SELECT i FROM Incident i JOIN FETCH i.device d LEFT JOIN FETCH i.rule r WHERE i.id = :id")
    Optional<Incident> findByIdWithDeviceAndRule(@Param("id") Long id);

    @Query("SELECT i FROM Incident i JOIN FETCH i.device d WHERE d.deviceKey = :deviceKey ORDER BY i.lastTriggeredAt DESC")
    List<Incident> findByDeviceKey(@Param("deviceKey") String deviceKey, Pageable pageable);

    @Query("SELECT i FROM Incident i JOIN FETCH i.device d WHERE i.updatedAt > :since ORDER BY i.updatedAt ASC")
    List<Incident> findUpdatedAfter(@Param("since") Instant since, Pageable pageable);

    @Query("SELECT i.severity, COUNT(i) FROM Incident i WHERE i.status IN ('OPEN', 'ACKNOWLEDGED') GROUP BY i.severity")
    List<Object[]> countActiveBySeverity();

    @Query("SELECT i.ruleNameSnapshot, COUNT(i) FROM Incident i GROUP BY i.ruleNameSnapshot ORDER BY COUNT(i) DESC")
    List<Object[]> countByRuleName(Pageable pageable);
}
