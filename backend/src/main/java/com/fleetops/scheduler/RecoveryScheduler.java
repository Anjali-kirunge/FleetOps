package com.fleetops.scheduler;

import com.fleetops.service.EventProcessingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Handles crash/restart recovery by sweeping events stuck in PROCESSING state
 * both immediately on startup and periodically during runtime.
 */
@Component
public class RecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RecoveryScheduler.class);

    private final EventProcessingService processingService;

    public RecoveryScheduler(EventProcessingService processingService) {
        this.processingService = processingService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartupRecover() {
        int recovered = processingService.recoverStaleProcessingEvents();
        if (recovered > 0) {
            log.info("Startup recovery reset {} stale PROCESSING event(s) to RECEIVED", recovered);
        }
    }

    @Scheduled(fixedDelay = 15000)
    public void periodicSweep() {
        try {
            processingService.recoverStaleProcessingEvents();
        } catch (Exception ex) {
            log.error("RecoveryScheduler sweep failed: {}", ex.getMessage());
        }
    }
}
