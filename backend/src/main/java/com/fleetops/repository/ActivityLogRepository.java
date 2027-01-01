package com.fleetops.repository;

import com.fleetops.entity.ActivityLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface ActivityLogRepository extends JpaRepository<ActivityLog, Long> {
    List<ActivityLog> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
    List<ActivityLog> findByCreatedAtAfterOrderByCreatedAtAscIdAsc(Instant since, Pageable pageable);
    List<ActivityLog> findByEntityTypeOrderByCreatedAtDescIdDesc(String entityType, Pageable pageable);
    List<ActivityLog> findByEntityTypeAndEntityIdOrderByCreatedAtAscIdAsc(String entityType, String entityId);
}
