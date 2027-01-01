package com.fleetops.repository;

import com.fleetops.entity.NotificationLog;
import com.fleetops.entity.NotificationStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface NotificationLogRepository extends JpaRepository<NotificationLog, Long> {

    @Query("""
            SELECT n FROM NotificationLog n JOIN FETCH n.incident i
            WHERE (n.status = 'PENDING' AND (n.nextRetryAt IS NULL OR n.nextRetryAt <= :now))
               OR (n.status = 'FAILED' AND (n.nextRetryAt IS NULL OR n.nextRetryAt <= :now))
            ORDER BY n.createdAt ASC
            """)
    List<NotificationLog> findDueForDelivery(@Param("now") Instant now, Pageable pageable);

    @Query("SELECT n FROM NotificationLog n JOIN FETCH n.incident i WHERE n.incident.id = :incidentId ORDER BY n.createdAt DESC")
    List<NotificationLog> findByIncidentId(@Param("incidentId") Long incidentId);

    @Query("SELECT n FROM NotificationLog n JOIN FETCH n.incident i ORDER BY n.updatedAt DESC, n.id DESC")
    List<NotificationLog> findRecent(Pageable pageable);

    long countByStatus(NotificationStatus status);
}
