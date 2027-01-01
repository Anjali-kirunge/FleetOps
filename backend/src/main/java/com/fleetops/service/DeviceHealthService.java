package com.fleetops.service;

import com.fleetops.dto.DeviceDtos.DeviceResponse;
import com.fleetops.entity.Device;
import com.fleetops.entity.DeviceStatus;
import com.fleetops.repository.DeviceRepository;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Evaluates device heartbeat liveness, marks silent devices OFFLINE, and triggers
 * DEVICE_OFFLINE_DURATION monitoring rules.
 */
@Service
public class DeviceHealthService {

    private static final Logger log = LoggerFactory.getLogger(DeviceHealthService.class);

    private final DeviceRepository deviceRepository;
    private final RuleEvaluationService ruleEvaluationService;
    private final ActivityLogService activityLogService;
    private final DashboardService dashboardService;
    private final RealtimeBroadcastService broadcastService;

    public DeviceHealthService(DeviceRepository deviceRepository,
                               RuleEvaluationService ruleEvaluationService,
                               ActivityLogService activityLogService,
                               DashboardService dashboardService,
                               RealtimeBroadcastService broadcastService) {
        this.deviceRepository = deviceRepository;
        this.ruleEvaluationService = ruleEvaluationService;
        this.activityLogService = activityLogService;
        this.dashboardService = dashboardService;
        this.broadcastService = broadcastService;
    }

    @Transactional
    public int evaluateDeviceHealth() {
        Instant now = Instant.now();
        List<Device> devices = deviceRepository.findAll();
        int transitionedOffline = 0;

        for (Device device : devices) {
            if (device.getLastSeenAt() == null) {
                continue;
            }
            long silentSeconds = Duration.between(device.getLastSeenAt(), now).getSeconds();
            if (device.getStatus() == DeviceStatus.ONLINE && silentSeconds > device.getOfflineThresholdSeconds()) {
                device.setStatus(DeviceStatus.OFFLINE);
                device.setOfflineSince(device.getLastSeenAt().plusSeconds(device.getOfflineThresholdSeconds()));
                Device saved = deviceRepository.save(device);
                transitionedOffline++;
                log.warn("Device marked OFFLINE key={} silent={}s threshold={}s",
                        saved.getDeviceKey(), silentSeconds, saved.getOfflineThresholdSeconds());
                activityLogService.record("DEVICE", saved.getDeviceKey(), "DEVICE_OFFLINE", "SYSTEM",
                        "Device " + saved.getDeviceKey() + " went OFFLINE (no heartbeat for " + silentSeconds + "s)", null);
                broadcastService.publishDevice(DeviceResponse.from(saved));
            }
            if (device.getStatus() == DeviceStatus.OFFLINE) {
                ruleEvaluationService.evaluateOfflineDuration(device, now);
            }
        }

        if (transitionedOffline > 0) {
            broadcastService.publishMetrics(dashboardService.getSummary());
        }
        return transitionedOffline;
    }
}
