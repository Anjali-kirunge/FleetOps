package com.fleetops.scheduler;

import com.fleetops.config.FleetOpsProperties;
import com.fleetops.service.DashboardService;
import com.fleetops.service.EventProcessingService;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "fleetops.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class EventProcessingWorker {

    private static final Logger log = LoggerFactory.getLogger(EventProcessingWorker.class);

    private final EventProcessingService processingService;
    private final DashboardService dashboardService;
    private final RealtimeBroadcastService broadcastService;
    private final FleetOpsProperties properties;

    public EventProcessingWorker(EventProcessingService processingService,
                                 DashboardService dashboardService,
                                 RealtimeBroadcastService broadcastService,
                                 FleetOpsProperties properties) {
        this.processingService = processingService;
        this.dashboardService = dashboardService;
        this.broadcastService = broadcastService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${fleetops.worker.poll-interval-ms:1000}")
    public void pollAndProcess() {
        try {
            int processed = processingService.processPendingBatch();
            if (processed > 0) {
                log.debug("Worker {} processed {} event(s)", properties.getWorker().getId(), processed);
                broadcastService.publishMetrics(dashboardService.getSummary());
            }
        } catch (Exception ex) {
            log.error("EventProcessingWorker encountered an unexpected error: {}", ex.getMessage(), ex);
        }
    }
}
