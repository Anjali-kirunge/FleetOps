package com.fleetops.service;

import com.fleetops.config.FleetOpsProperties;
import com.fleetops.dto.DeviceDtos.CreateDeviceRequest;
import com.fleetops.dto.DeviceDtos.DeviceResponse;
import com.fleetops.dto.DeviceDtos.UpdateDeviceRequest;
import com.fleetops.entity.Device;
import com.fleetops.entity.DeviceStatus;
import com.fleetops.exception.ConflictException;
import com.fleetops.exception.ResourceNotFoundException;
import com.fleetops.repository.DeviceRepository;
import com.fleetops.websocket.RealtimeBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class DeviceService {

    private static final Logger log = LoggerFactory.getLogger(DeviceService.class);

    private final DeviceRepository deviceRepository;
    private final ActivityLogService activityLogService;
    private final RealtimeBroadcastService broadcastService;
    private final FleetOpsProperties properties;

    public DeviceService(DeviceRepository deviceRepository,
                         ActivityLogService activityLogService,
                         RealtimeBroadcastService broadcastService,
                         FleetOpsProperties properties) {
        this.deviceRepository = deviceRepository;
        this.activityLogService = activityLogService;
        this.broadcastService = broadcastService;
        this.properties = properties;
    }

    @Transactional
    public DeviceResponse create(CreateDeviceRequest req) {
        if (deviceRepository.existsByDeviceKey(req.deviceKey().trim())) {
            throw new ConflictException("Device with key '" + req.deviceKey() + "' already exists");
        }
        Device device = new Device();
        device.setDeviceKey(req.deviceKey().trim());
        device.setName(req.name().trim());
        device.setDeviceType(req.deviceType().trim());
        device.setLocation(req.location());
        device.setFirmwareVersion(req.firmwareVersion());
        device.setStatus(DeviceStatus.UNKNOWN);
        device.setOfflineThresholdSeconds(req.offlineThresholdSeconds() != null
                ? req.offlineThresholdSeconds()
                : properties.getHealthMonitor().getDefaultOfflineThresholdSeconds());
        device.setMetadataJson(req.metadataJson());

        Device saved = deviceRepository.save(device);
        log.info("Registered device key={} type={}", saved.getDeviceKey(), saved.getDeviceType());
        activityLogService.record("DEVICE", saved.getDeviceKey(), "DEVICE_REGISTERED", "OPERATOR",
                "Registered device " + saved.getName() + " (" + saved.getDeviceKey() + ")", null);
        DeviceResponse response = DeviceResponse.from(saved);
        broadcastService.publishDevice(response);
        return response;
    }

    @Transactional
    public Device getOrAutoRegister(String deviceKey, String source) {
        return deviceRepository.findByDeviceKey(deviceKey).orElseGet(() -> {
            if (!properties.getIngestion().isAutoRegisterDevices()) {
                throw new ResourceNotFoundException("Device '" + deviceKey + "' is not registered");
            }
            Device d = new Device();
            d.setDeviceKey(deviceKey);
            d.setName("Auto-Registered " + deviceKey);
            d.setDeviceType(inferDeviceType(deviceKey, source));
            d.setLocation("Unassigned");
            d.setFirmwareVersion("1.0.0");
            d.setStatus(DeviceStatus.ONLINE);
            d.setLastSeenAt(Instant.now());
            d.setOfflineThresholdSeconds(properties.getHealthMonitor().getDefaultOfflineThresholdSeconds());
            Device saved = deviceRepository.save(d);
            log.info("Auto-registered device key={} from source={}", saved.getDeviceKey(), source);
            activityLogService.record("DEVICE", saved.getDeviceKey(), "DEVICE_AUTO_REGISTERED", "SYSTEM",
                    "Auto-registered device " + saved.getDeviceKey() + " upon first telemetry event", null);
            broadcastService.publishDevice(DeviceResponse.from(saved));
            return saved;
        });
    }

    @Transactional
    public DeviceResponse update(Long id, UpdateDeviceRequest req) {
        Device device = findEntity(id);
        if (req.name() != null && !req.name().isBlank()) device.setName(req.name().trim());
        if (req.deviceType() != null && !req.deviceType().isBlank()) device.setDeviceType(req.deviceType().trim());
        if (req.location() != null) device.setLocation(req.location());
        if (req.firmwareVersion() != null) device.setFirmwareVersion(req.firmwareVersion());
        if (req.offlineThresholdSeconds() != null) device.setOfflineThresholdSeconds(req.offlineThresholdSeconds());
        if (req.metadataJson() != null) device.setMetadataJson(req.metadataJson());
        if (req.status() != null && req.status() != device.getStatus()) {
            DeviceStatus oldStatus = device.getStatus();
            device.setStatus(req.status());
            if (req.status() == DeviceStatus.OFFLINE && device.getOfflineSince() == null) {
                device.setOfflineSince(Instant.now());
            } else if (req.status() == DeviceStatus.ONLINE) {
                device.setOfflineSince(null);
                device.setLastSeenAt(Instant.now());
            }
            activityLogService.record("DEVICE", device.getDeviceKey(), "DEVICE_STATUS_UPDATED", "OPERATOR",
                    "Device " + device.getDeviceKey() + " status changed " + oldStatus + " → " + req.status(), null);
        } else {
            activityLogService.record("DEVICE", device.getDeviceKey(), "DEVICE_UPDATED", "OPERATOR",
                    "Updated metadata for device " + device.getDeviceKey(), null);
        }

        Device saved = deviceRepository.save(device);
        DeviceResponse response = DeviceResponse.from(saved);
        broadcastService.publishDevice(response);
        return response;
    }

    @Transactional
    public void delete(Long id) {
        Device device = findEntity(id);
        String key = device.getDeviceKey();
        deviceRepository.delete(device);
        log.info("Deleted device key={}", key);
        activityLogService.record("DEVICE", key, "DEVICE_DELETED", "OPERATOR",
                "Deleted device " + key + " and its associated telemetry", null);
    }

    @Transactional(readOnly = true)
    public List<DeviceResponse> listAll(DeviceStatus status, String query) {
        return deviceRepository.findAllByOrderByNameAsc().stream()
                .filter(d -> status == null || d.getStatus() == status)
                .filter(d -> query == null || query.isBlank()
                        || d.getDeviceKey().toLowerCase().contains(query.toLowerCase())
                        || d.getName().toLowerCase().contains(query.toLowerCase())
                        || d.getDeviceType().toLowerCase().contains(query.toLowerCase())
                        || (d.getLocation() != null && d.getLocation().toLowerCase().contains(query.toLowerCase())))
                .map(DeviceResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public DeviceResponse getById(Long id) {
        return DeviceResponse.from(findEntity(id));
    }

    @Transactional(readOnly = true)
    public DeviceResponse getByKey(String key) {
        return DeviceResponse.from(deviceRepository.findByDeviceKey(key)
                .orElseThrow(() -> new ResourceNotFoundException("Device '" + key + "' not found")));
    }

    @Transactional(readOnly = true)
    public Device findEntity(Long id) {
        return deviceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Device with id " + id + " not found"));
    }

    @Transactional(readOnly = true)
    public List<DeviceResponse> getUpdatedAfter(Instant since) {
        return deviceRepository.findByUpdatedAtAfterOrderByUpdatedAtAsc(since).stream()
                .map(DeviceResponse::from)
                .toList();
    }

    private String inferDeviceType(String deviceKey, String source) {
        String lower = (deviceKey + " " + (source == null ? "" : source)).toLowerCase();
        if (lower.contains("temp") || lower.contains("cold") || lower.contains("freezer")) return "TEMP_SENSOR";
        if (lower.contains("hvac") || lower.contains("cool")) return "HVAC_UNIT";
        if (lower.contains("rack") || lower.contains("srv")) return "EDGE_SERVER";
        if (lower.contains("gw") || lower.contains("gate")) return "EDGE_GATEWAY";
        return "IOT_SENSOR";
    }
}
