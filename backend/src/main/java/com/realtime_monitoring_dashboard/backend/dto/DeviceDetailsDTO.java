package com.realtime_monitoring_dashboard.backend.dto;

import java.time.Instant;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviceDetailsDTO {
    private Long deviceId;
    private String osName;
    private String osRelease;
    private String osVersion;
    private String architecture;
    private Integer cpuLogicalCores;
    private Integer cpuPhysicalCores;
    private Long ramTotalBytes;
    private List<DiskInfoDTO> disks;
    private Instant bootTime;
    private String ipAddress;
    private String agentVersion;
    private String pythonVersion;
    private Instant updatedAt;
}
