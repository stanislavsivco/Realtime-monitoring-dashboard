package com.realtime_monitoring_dashboard.backend.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.realtime_monitoring_dashboard.backend.model.DeviceDetails;

public interface DeviceDetailsRepository extends JpaRepository<DeviceDetails, Long> {

    @EntityGraph(attributePaths = "disks")
    Optional<DeviceDetails> findByDeviceId(Long deviceId);
}
