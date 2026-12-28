package com.realtime_monitoring_dashboard.backend.dto;

import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum MetricRange {

    SIX_HOURS("6h", Duration.ofHours(6), Duration.ofMinutes(1)),
    ONE_DAY("24h", Duration.ofDays(1), Duration.ofMinutes(5)),
    SEVEN_DAYS("7d", Duration.ofDays(7), Duration.ofMinutes(30));

    private final String value;
    private final Duration length;
    private final Duration bucket;

    public static MetricRange fromValue(String value) {
        String normalized = value == null ? "" : value.trim();
        return Arrays.stream(values())
                .filter(range -> range.value.equalsIgnoreCase(normalized))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("range must be one of " + allowedValues()));
    }

    private static String allowedValues() {
        return Arrays.stream(values()).map(MetricRange::getValue).collect(Collectors.joining(", "));
    }
}
