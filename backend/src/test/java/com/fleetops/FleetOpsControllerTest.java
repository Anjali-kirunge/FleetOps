package com.fleetops;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fleetops.repository.*;
import com.fleetops.service.FaultInjectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FleetOpsControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private FaultInjectionService faultInjectionService;
    @Autowired private DeviceRepository deviceRepository;
    @Autowired private DeviceEventRepository eventRepository;
    @Autowired private MonitoringRuleRepository ruleRepository;
    @Autowired private IncidentRepository incidentRepository;
    @Autowired private IncidentEventRepository incidentEventRepository;
    @Autowired private RuleEvaluationRepository ruleEvaluationRepository;
    @Autowired private NotificationLogRepository notificationLogRepository;
    @Autowired private ActivityLogRepository activityLogRepository;

    @BeforeEach
    void clean() {
        faultInjectionService.resetAll();
        ruleEvaluationRepository.deleteAll();
        incidentEventRepository.deleteAll();
        notificationLogRepository.deleteAll();
        incidentRepository.deleteAll();
        eventRepository.deleteAll();
        ruleRepository.deleteAll();
        deviceRepository.deleteAll();
        activityLogRepository.deleteAll();
    }

    @Test
    @DisplayName("Invalid event payload returns structured 400 Bad Request with field details")
    void invalidPayloadReturns400() throws Exception {
        mockMvc.perform(post("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"\",\"deviceKey\":\"\",\"payload\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.eventId").exists())
                .andExpect(jsonPath("$.details.deviceKey").exists());
    }

    @Test
    @DisplayName("Event ingestion returns 202 for new, 200 for duplicate, and 429 + Retry-After when saturated")
    void ingestionHttpContractsAndBackpressure() throws Exception {
        String eventJson = objectMapper.writeValueAsString(Map.of(
                "eventId", "http-evt-1",
                "deviceKey", "http-dev-1",
                "eventType", "TEMPERATURE_READING",
                "source", "mockmvc",
                "timestamp", Instant.now().toString(),
                "payload", Map.of("temperature", 6.5)
        ));

        mockMvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON).content(eventJson))
                .andExpect(status().isAccepted())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.duplicate").value(false));

        mockMvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON).content(eventJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        // Fill remaining capacity (max-pending-events = 5 in test profile)
        for (int i = 2; i <= 5; i++) {
            String json = objectMapper.writeValueAsString(Map.of(
                    "eventId", "http-evt-" + i,
                    "deviceKey", "http-dev-1",
                    "eventType", "HEARTBEAT",
                    "source", "mockmvc",
                    "timestamp", Instant.now().toString(),
                    "payload", Map.of("i", i)
            ));
            mockMvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isAccepted());
        }

        // 6th pending event triggers 429 Too Many Requests with Retry-After header
        String overflowJson = objectMapper.writeValueAsString(Map.of(
                "eventId", "http-evt-overflow",
                "deviceKey", "http-dev-1",
                "eventType", "HEARTBEAT",
                "source", "mockmvc",
                "timestamp", Instant.now().toString(),
                "payload", Map.of("i", 6)
        ));
        mockMvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON).content(overflowJson))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("BACKPRESSURE_LIMIT_REACHED"));
    }

    @Test
    @DisplayName("Rule CRUD, toggle, health check, and missed-update sync endpoint work cleanly")
    void rulesHealthAndSyncEndpoints() throws Exception {
        String ruleJson = objectMapper.writeValueAsString(Map.of(
                "name", "API Rule Test",
                "ruleType", "TEMPERATURE_THRESHOLD",
                "severity", "HIGH",
                "thresholdValue", 40.0,
                "comparisonOperator", "GT"
        ));

        String response = mockMvc.perform(post("/api/v1/rules").contentType(MediaType.APPLICATION_JSON).content(ruleJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.enabled").value(true))
                .andReturn().getResponse().getContentAsString();
        Long ruleId = objectMapper.readTree(response).get("id").asLong();

        mockMvc.perform(patch("/api/v1/rules/" + ruleId + "/toggle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value("UP"));

        mockMvc.perform(get("/api/v1/sync"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serverTime").exists())
                .andExpect(jsonPath("$.summary").exists());

        mockMvc.perform(delete("/api/v1/rules/" + ruleId))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("POST /api/v1/rules/simulate evaluates sample event cleanly without side effects")
    void simulateRuleEndpoint() throws Exception {
        String ruleJson = objectMapper.writeValueAsString(Map.of(
                "name", "HTTP Sim Rule > 80C",
                "ruleType", "TEMPERATURE_THRESHOLD",
                "severity", "CRITICAL",
                "thresholdValue", 80.0,
                "comparisonOperator", "GT"
        ));
        String created = mockMvc.perform(post("/api/v1/rules").contentType(MediaType.APPLICATION_JSON).content(ruleJson))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long ruleId = objectMapper.readTree(created).get("id").asLong();

        String simReq = objectMapper.writeValueAsString(Map.of(
                "ruleId", ruleId,
                "deviceKey", "DEVICE101",
                "eventType", "TEMPERATURE_READING",
                "payload", Map.of("temperature", 95.0)
        ));
        mockMvc.perform(post("/api/v1/rules/simulate").contentType(MediaType.APPLICATION_JSON).content(simReq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("MATCH"))
                .andExpect(jsonPath("$.matched").value(true))
                .andExpect(jsonPath("$.expectedSeverity").value("CRITICAL"))
                .andExpect(jsonPath("$.expectedAction").value("CREATE_INCIDENT"))
                .andExpect(jsonPath("$.simulationOnly").value(true));

        org.junit.jupiter.api.Assertions.assertEquals(0, eventRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(0, incidentRepository.count());
    }
}
