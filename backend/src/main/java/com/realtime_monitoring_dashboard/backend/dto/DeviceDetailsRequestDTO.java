package com.realtime_monitoring_dashboard.backend.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviceDetailsRequestDTO {

    @NotNull
    @Positive
    private Long deviceId;

    @NotBlank
    @Size(max = 100)
    private String osName;

    @Size(max = 100)
    private String osRelease;

    @Size(max = 255)
    private String osVersion;

    @Size(max = 50)
    private String architecture;

    @NotNull
    @Positive
    @Max(4096)
    private Integer cpuLogicalCores;

    @Positive
    @Max(4096)
    private Integer cpuPhysicalCores;

    @NotNull
    @Positive
    private Long ramTotalBytes;

    @NotNull
    @Size(max = 64)
    private List<@NotNull @Valid DiskInfoDTO> disks;

    @NotNull
    private Instant bootTime;

    @Size(max = 45)
    @Pattern(regexp = "[0-9A-Fa-f.:]+", message = "must be an IPv4 or IPv6 address")
    private String ipAddress;

    @Size(max = 32)
    private String agentVersion;

    @Size(max = 32)
    private String pythonVersion;
}
