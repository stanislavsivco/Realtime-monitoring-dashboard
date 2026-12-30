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
public class MetricTrendDTO {
    private TrendStatus status;
    private Double currentValue;
    private Double limit;
    private Double ratePerHour;
    private Double r2;
    private long samples;
    private Double hoursUntilLimit;
    private Instant reachesLimitAt;
}
