package com.realtime_monitoring_dashboard.backend.service;

import java.time.Duration;

import com.realtime_monitoring_dashboard.backend.model.AlertType;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum TrendMetric {

    DISK("Disk", AlertType.DISK_TREND, Duration.ofHours(24), Duration.ofDays(30), Duration.ofDays(7)),
    RAM("RAM", AlertType.RAM_TREND, Duration.ofHours(3), Duration.ofHours(24), Duration.ofHours(2));

    private final String label;
    private final AlertType alertType;
    private final Duration window;
    private final Duration horizon;
    private final Duration warnWithin;
}
