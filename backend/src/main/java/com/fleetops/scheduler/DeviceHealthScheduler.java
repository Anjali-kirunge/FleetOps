package com.fleetops.scheduler;

import com.fleetops.service.DeviceHealthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically invokes DeviceHealthService to detect disconnected devices
 * and evaluate DEVICE_OFFLINE_DURATION rules.
 */
@Component
@ConditionalOnProperty(prefix = "fleetops.health-monitor", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DeviceHealthScheduler {

    private static final Logger log = LoggerFactory.getLogger(DeviceHealthScheduler.class);

    private final DeviceHealthService healthService;

    public DeviceHealthScheduler(DeviceHealthService healthService) {
        this.healthService = healthService;
    }

    @Scheduled(fixedDelayString = "${fleetops.health-monitor.interval-ms:5000}")
    public void evaluateDeviceHealth() {
        try {
            healthService.evaluateDeviceHealth();
        } catch (Exception ex) {
            log.error("DeviceHealthScheduler error: {}", ex.getMessage(), ex);
        }
    }
}
