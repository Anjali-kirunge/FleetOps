package com.fleetops.service;

import com.fleetops.dto.OpsDtos.ActivityLogResponse;
import com.fleetops.entity.ActivityLog;
import com.fleetops.repository.ActivityLogRepository;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class ActivityLogService {

    private final ActivityLogRepository activityLogRepository;
    private final RealtimeBroadcastService broadcastService;

    public ActivityLogService(ActivityLogRepository activityLogRepository, RealtimeBroadcastService broadcastService) {
        this.activityLogRepository = activityLogRepository;
        this.broadcastService = broadcastService;
    }

    @Transactional
    public ActivityLog record(String entityType, String entityId, String action, String actor, String summary, String detailsJson) {
        ActivityLog entry = new ActivityLog();
        entry.setEntityType(entityType);
        entry.setEntityId(entityId);
        entry.setAction(action);
        entry.setActor(actor == null || actor.isBlank() ? "SYSTEM" : actor);
        entry.setSummary(summary.length() > 495 ? summary.substring(0, 495) + "..." : summary);
        entry.setDetailsJson(detailsJson);
        ActivityLog saved = activityLogRepository.save(entry);
        broadcastService.publishActivity(ActivityLogResponse.from(saved));
        return saved;
    }

    @Transactional(readOnly = true)
    public List<ActivityLogResponse> getRecent(int limit, String entityType) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        List<ActivityLog> logs = (entityType != null && !entityType.isBlank())
                ? activityLogRepository.findByEntityTypeOrderByCreatedAtDescIdDesc(entityType.toUpperCase(), PageRequest.of(0, safeLimit))
                : activityLogRepository.findAllByOrderByCreatedAtDescIdDesc(PageRequest.of(0, safeLimit));
        return logs.stream().map(ActivityLogResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ActivityLogResponse> getSince(Instant since, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        return activityLogRepository.findByCreatedAtAfterOrderByCreatedAtAscIdAsc(since, PageRequest.of(0, safeLimit))
                .stream().map(ActivityLogResponse::from).toList();
    }
}
