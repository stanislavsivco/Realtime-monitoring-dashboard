package com.realtime_monitoring_dashboard.backend.dto;

import java.time.Instant;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MetricBucketDTO {
    private Instant timestamp;
    private long samples;
    private Double avgCpu;
    private Double minCpu;
    private Double maxCpu;
    private Double avgRam;
    private Double minRam;
    private Double maxRam;
    private Double avgDisk;
    private Double minDisk;
    private Double maxDisk;
    private Double avgLatencyMs;
    private Double minLatencyMs;
    private Double maxLatencyMs;
    private Double avgNetworkInMbps;
    private Double minNetworkInMbps;
    private Double maxNetworkInMbps;
    private Double avgNetworkOutMbps;
    private Double minNetworkOutMbps;
    private Double maxNetworkOutMbps;
}
