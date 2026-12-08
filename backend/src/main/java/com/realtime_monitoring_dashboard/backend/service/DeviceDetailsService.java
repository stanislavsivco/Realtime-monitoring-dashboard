package com.realtime_monitoring_dashboard.backend.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.DiskInfoDTO;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceDetails;
import com.realtime_monitoring_dashboard.backend.model.DiskInfo;
import com.realtime_monitoring_dashboard.backend.repository.DeviceDetailsRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class DeviceDetailsService {

    private final DeviceRepository deviceRepository;
    private final DeviceDetailsRepository deviceDetailsRepository;

    @Transactional
    public void saveDetails(DeviceDetailsRequestDTO request) {
        Device device = deviceRepository.findById(request.getDeviceId())
                .orElseThrow(() -> deviceNotFound(request.getDeviceId()));

        DeviceDetails details = deviceDetailsRepository.findByDeviceId(device.getId())
                .orElseGet(() -> DeviceDetails.builder().device(device).build());

        details.setOsName(request.getOsName());
        details.setOsRelease(request.getOsRelease());
        details.setOsVersion(request.getOsVersion());
        details.setArchitecture(request.getArchitecture());
        details.setCpuLogicalCores(request.getCpuLogicalCores());
        details.setCpuPhysicalCores(request.getCpuPhysicalCores());
        details.setRamTotalBytes(request.getRamTotalBytes());
        details.getDisks().clear();
        request.getDisks().forEach(disk -> details.getDisks().add(new DiskInfo(disk.getMountpoint(), disk.getTotalBytes())));
        details.setBootTime(toLocalDateTime(request.getBootTime()));
        details.setIpAddress(request.getIpAddress());
        details.setAgentVersion(request.getAgentVersion());
        details.setPythonVersion(request.getPythonVersion());
        details.setUpdatedAt(LocalDateTime.now());

        deviceDetailsRepository.save(details);
    }

    @Transactional(readOnly = true)
    public DeviceDetailsDTO getDetails(Long deviceId) {
        if (!deviceRepository.existsById(deviceId)) {
            throw deviceNotFound(deviceId);
        }

        return deviceDetailsRepository.findByDeviceId(deviceId)
                .map(details -> mapToDTO(deviceId, details))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Device with ID " + deviceId + " has not reported its details yet"));
    }

    private ResourceNotFoundException deviceNotFound(Long deviceId) {
        return new ResourceNotFoundException("Device with ID " + deviceId + " does not exist");
    }

    private static LocalDateTime toLocalDateTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private static Instant toInstant(LocalDateTime dateTime) {
        return dateTime.atZone(ZoneId.systemDefault()).toInstant();
    }

    private DeviceDetailsDTO mapToDTO(Long deviceId, DeviceDetails details) {
        return DeviceDetailsDTO.builder()
                .deviceId(deviceId)
                .osName(details.getOsName())
                .osRelease(details.getOsRelease())
                .osVersion(details.getOsVersion())
                .architecture(details.getArchitecture())
                .cpuLogicalCores(details.getCpuLogicalCores())
                .cpuPhysicalCores(details.getCpuPhysicalCores())
                .ramTotalBytes(details.getRamTotalBytes())
                .disks(details.getDisks().stream()
                        .map(disk -> new DiskInfoDTO(disk.getMountpoint(), disk.getTotalBytes()))
                        .toList())
                .bootTime(toInstant(details.getBootTime()))
                .ipAddress(details.getIpAddress())
                .agentVersion(details.getAgentVersion())
                .pythonVersion(details.getPythonVersion())
                .updatedAt(toInstant(details.getUpdatedAt()))
                .build();
    }
}
