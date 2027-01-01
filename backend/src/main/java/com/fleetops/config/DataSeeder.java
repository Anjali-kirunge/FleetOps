package com.fleetops.config;

import com.fleetops.entity.*;
import com.fleetops.repository.DeviceRepository;
import com.fleetops.repository.MonitoringRuleRepository;
import com.fleetops.service.ActivityLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Seeds initial fleet devices and baseline monitoring rules on an empty database
 * so operators can immediately run the simulator and observe real events/incidents.
 * Does NOT seed fake events or hardcoded incidents.
 */
@Component
@ConditionalOnProperty(prefix = "fleetops.seed", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final DeviceRepository deviceRepository;
    private final MonitoringRuleRepository ruleRepository;
    private final ActivityLogService activityLogService;

    public DataSeeder(DeviceRepository deviceRepository,
                      MonitoringRuleRepository ruleRepository,
                      ActivityLogService activityLogService) {
        this.deviceRepository = deviceRepository;
        this.ruleRepository = ruleRepository;
        this.activityLogService = activityLogService;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedDevices();
        seedRules();
    }

    private void seedDevices() {
        if (deviceRepository.count() > 0) return;
        saveDevice("cold-room-01", "Cold Storage Vault A", "TEMP_SENSOR", "Warehouse Bay 1 · BLR", "v2.4.1", 30);
        saveDevice("cold-room-02", "Vaccine Freezer B2", "TEMP_SENSOR", "Pharma Wing · BLR", "v2.4.1", 30);
        saveDevice("hvac-unit-01", "Rooftop HVAC Chiller", "HVAC_UNIT", "HQ Tower Floor 8", "v3.1.0", 40);
        saveDevice("edge-gw-01", "Factory Edge Gateway", "EDGE_GATEWAY", "Plant Line 3 · PNQ", "v4.0.2", 35);
        saveDevice("rack-srv-01", "Inference Rack Node 01", "EDGE_SERVER", "DC-South Cage 4", "v5.2.0", 40);
        log.info("Seeded {} initial fleet devices", deviceRepository.count());
        activityLogService.record("SYSTEM", "bootstrap", "SEED_COMPLETE", "SYSTEM",
                "Initialized FleetOps with 5 registered devices and baseline monitoring rules", null);
    }

    private void seedRules() {
        if (ruleRepository.count() > 0) return;

        MonitoringRule highTemp = new MonitoringRule();
        highTemp.setName("Critical Overheat (> 8.0°C Cold Storage)");
        highTemp.setDescription("Triggers when cold storage temperature sensors report > 8.0°C");
        highTemp.setRuleType(RuleType.TEMPERATURE_THRESHOLD);
        highTemp.setSeverity(Severity.CRITICAL);
        highTemp.setEnabled(true);
        highTemp.setTargetDeviceType("TEMP_SENSOR");
        highTemp.setThresholdValue(8.0);
        highTemp.setComparisonOperator(ComparisonOperator.GT);
        highTemp.setDedupWindowSeconds(300);
        ruleRepository.save(highTemp);

        MonitoringRule globalTemp = new MonitoringRule();
        globalTemp.setName("Thermal Spike (> 75°C Compute/HVAC)");
        globalTemp.setDescription("Detects thermal spikes above 75°C on any device");
        globalTemp.setRuleType(RuleType.TEMPERATURE_THRESHOLD);
        globalTemp.setSeverity(Severity.HIGH);
        globalTemp.setEnabled(true);
        globalTemp.setThresholdValue(75.0);
        globalTemp.setComparisonOperator(ComparisonOperator.GT);
        globalTemp.setDedupWindowSeconds(300);
        ruleRepository.save(globalTemp);

        MonitoringRule offlineRule = new MonitoringRule();
        offlineRule.setName("Sustained Device Offline (>= 15s)");
        offlineRule.setDescription("Creates an incident when a device stays offline for 15 seconds or longer");
        offlineRule.setRuleType(RuleType.DEVICE_OFFLINE_DURATION);
        offlineRule.setSeverity(Severity.HIGH);
        offlineRule.setEnabled(true);
        offlineRule.setThresholdValue(15.0);
        offlineRule.setComparisonOperator(ComparisonOperator.GTE);
        offlineRule.setDedupWindowSeconds(600);
        ruleRepository.save(offlineRule);

        MonitoringRule errorEvent = new MonitoringRule();
        errorEvent.setName("Critical Hardware Error Event");
        errorEvent.setDescription("Triggers immediately upon receiving an ERROR_CODE event from any device");
        errorEvent.setRuleType(RuleType.EVENT_TYPE_MATCH);
        errorEvent.setSeverity(Severity.CRITICAL);
        errorEvent.setEnabled(true);
        errorEvent.setEventTypeMatch("ERROR_CODE");
        errorEvent.setDedupWindowSeconds(300);
        ruleRepository.save(errorEvent);

        MonitoringRule batteryLow = new MonitoringRule();
        batteryLow.setName("Low Battery Warning");
        batteryLow.setDescription("Triggers when a device emits a BATTERY_LOW alert event");
        batteryLow.setRuleType(RuleType.EVENT_TYPE_MATCH);
        batteryLow.setSeverity(Severity.MEDIUM);
        batteryLow.setEnabled(true);
        batteryLow.setEventTypeMatch("BATTERY_LOW");
        batteryLow.setDedupWindowSeconds(600);
        ruleRepository.save(batteryLow);

        log.info("Seeded {} baseline monitoring rules", ruleRepository.count());
    }

    private void saveDevice(String key, String name, String type, String location, String fw, int offlineSec) {
        Device d = new Device();
        d.setDeviceKey(key);
        d.setName(name);
        d.setDeviceType(type);
        d.setLocation(location);
        d.setFirmwareVersion(fw);
        d.setStatus(DeviceStatus.UNKNOWN);
        d.setOfflineThresholdSeconds(offlineSec);
        deviceRepository.save(d);
    }
}
