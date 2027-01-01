package com.fleetops.scheduler;

import com.fleetops.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "fleetops.notifications", name = "enabled", havingValue = "true", matchIfMissing = true)
public class NotificationRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetryScheduler.class);

    private final NotificationService notificationService;

    public NotificationRetryScheduler(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Scheduled(fixedDelayString = "${fleetops.notifications.interval-ms:3000}")
    public void dispatchPending() {
        try {
            int count = notificationService.processDueNotifications();
            if (count > 0) {
                log.debug("NotificationRetryScheduler processed {} notification(s)", count);
            }
        } catch (Exception ex) {
            log.error("NotificationRetryScheduler error: {}", ex.getMessage());
        }
    }
}
