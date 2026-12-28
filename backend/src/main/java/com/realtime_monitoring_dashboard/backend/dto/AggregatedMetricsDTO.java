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
public class AggregatedMetricsDTO {
    private Long deviceId;
    private String range;
    private long bucketSeconds;
    private Instant from;
    private Instant to;
    private List<MetricBucketDTO> buckets;
}
