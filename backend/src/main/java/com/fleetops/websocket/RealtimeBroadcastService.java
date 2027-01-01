package com.fleetops.websocket;

import com.fleetops.dto.DeviceDtos.DeviceResponse;
import com.fleetops.dto.EventDtos.EventResponse;
import com.fleetops.dto.IncidentDtos.IncidentResponse;
import com.fleetops.dto.OpsDtos.ActivityLogResponse;
import com.fleetops.dto.OpsDtos.DashboardSummaryResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
public class RealtimeBroadcastService {

    private static final Logger log = LoggerFactory.getLogger(RealtimeBroadcastService.class);

    private final SimpMessagingTemplate messagingTemplate;

    public RealtimeBroadcastService(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public void publishDevice(DeviceResponse device) {
        safeSend("/topic/devices", device);
    }

    public void publishEvent(EventResponse event) {
        safeSend("/topic/events", event);
    }

    public void publishIncident(IncidentResponse incident) {
        safeSend("/topic/incidents", incident);
    }

    public void publishActivity(ActivityLogResponse activity) {
        safeSend("/topic/activity", activity);
    }

    public void publishMetrics(DashboardSummaryResponse summary) {
        safeSend("/topic/metrics", summary);
    }

    private void safeSend(String destination, Object payload) {
        try {
            messagingTemplate.convertAndSend(destination, payload);
        } catch (Exception ex) {
            log.warn("Failed to broadcast WebSocket message to {}: {}", destination, ex.getMessage());
        }
    }
}
