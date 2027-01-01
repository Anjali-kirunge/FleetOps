package com.fleetops.repository;

import com.fleetops.entity.Device;
import com.fleetops.entity.DeviceStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DeviceRepository extends JpaRepository<Device, Long> {
    Optional<Device> findByDeviceKey(String deviceKey);
    boolean existsByDeviceKey(String deviceKey);
    List<Device> findByStatus(DeviceStatus status);
    List<Device> findByUpdatedAtAfterOrderByUpdatedAtAsc(Instant since);
    long countByStatus(DeviceStatus status);
    List<Device> findAllByOrderByNameAsc();
}
