package com.fleetops.repository;

import com.fleetops.entity.IncidentEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface IncidentEventRepository extends JpaRepository<IncidentEvent, Long> {
    boolean existsByIncidentIdAndEventId(Long incidentId, Long eventId);

    @Query("SELECT ie FROM IncidentEvent ie JOIN FETCH ie.event e WHERE ie.incident.id = :incidentId ORDER BY e.eventTimestamp DESC, ie.id DESC")
    List<IncidentEvent> findByIncidentIdWithEvent(@Param("incidentId") Long incidentId);

    long countByIncidentId(Long incidentId);
}
