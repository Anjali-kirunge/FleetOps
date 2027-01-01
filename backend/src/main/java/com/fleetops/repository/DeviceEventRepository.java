package com.fleetops.repository;

import com.fleetops.entity.DeviceEvent;
import com.fleetops.entity.ProcessingStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DeviceEventRepository extends JpaRepository<DeviceEvent, Long> {

    Optional<DeviceEvent> findByEventId(String eventId);
    boolean existsByEventId(String eventId);

    long countByProcessingStatus(ProcessingStatus status);
    long countByProcessingStatusIn(Collection<ProcessingStatus> statuses);
    long countByOutOfOrderTrue();
    long countByReceivedAtAfter(Instant since);

    @Query("""
            SELECT e FROM DeviceEvent e
            WHERE (e.processingStatus = 'RECEIVED')
               OR (e.processingStatus = 'FAILED' AND (e.nextRetryAt IS NULL OR e.nextRetryAt <= :now))
            ORDER BY e.receivedAt ASC, e.id ASC
            """)
    List<DeviceEvent> findReadyForProcessing(@Param("now") Instant now, Pageable pageable);

    @Query("""
            SELECT e FROM DeviceEvent e
            WHERE e.processingStatus = 'PROCESSING'
              AND e.lockedAt IS NOT NULL
              AND e.lockedAt < :cutoff
            ORDER BY e.lockedAt ASC
            """)
    List<DeviceEvent> findStaleProcessing(@Param("cutoff") Instant cutoff);

    @Modifying
    @Query("""
            UPDATE DeviceEvent e
            SET e.processingStatus = 'PROCESSING', e.workerId = :workerId, e.lockedAt = :now, e.updatedAt = :now
            WHERE e.id = :id AND e.processingStatus IN ('RECEIVED', 'FAILED')
            """)
    int claimEvent(@Param("id") Long id, @Param("workerId") String workerId, @Param("now") Instant now);

    @Query("""
            SELECT e FROM DeviceEvent e
            WHERE (:deviceKey IS NULL OR e.deviceKey = :deviceKey)
              AND (:eventType IS NULL OR e.eventType = :eventType)
              AND (:status IS NULL OR e.processingStatus = :status)
              AND (:outOfOrder IS NULL OR e.outOfOrder = :outOfOrder)
            ORDER BY e.receivedAt DESC, e.id DESC
            """)
    Page<DeviceEvent> search(
            @Param("deviceKey") String deviceKey,
            @Param("eventType") String eventType,
            @Param("status") ProcessingStatus status,
            @Param("outOfOrder") Boolean outOfOrder,
            Pageable pageable);

    List<DeviceEvent> findByDeviceKeyOrderByEventTimestampDesc(String deviceKey, Pageable pageable);
    List<DeviceEvent> findByReceivedAtAfterOrderByReceivedAtAsc(Instant since, Pageable pageable);
    List<DeviceEvent> findByProcessingStatusInOrderByUpdatedAtDesc(Collection<ProcessingStatus> statuses, Pageable pageable);

    @Query("""
            SELECT e.deviceKey, COUNT(e) FROM DeviceEvent e
            GROUP BY e.deviceKey
            ORDER BY COUNT(e) DESC
            """)
    List<Object[]> countEventsByDevice(Pageable pageable);

    @Query("""
            SELECT e.eventType, COUNT(e) FROM DeviceEvent e
            GROUP BY e.eventType
            ORDER BY COUNT(e) DESC
            """)
    List<Object[]> countEventsByType();

    @Query("""
            SELECT e FROM DeviceEvent e
            WHERE e.receivedAt >= :since
            ORDER BY e.receivedAt ASC
            """)
    List<DeviceEvent> findEventsSince(@Param("since") Instant since);
}
