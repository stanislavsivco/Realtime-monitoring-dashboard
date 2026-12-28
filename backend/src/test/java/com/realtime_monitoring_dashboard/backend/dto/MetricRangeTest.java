package com.realtime_monitoring_dashboard.backend.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class MetricRangeTest {

    @ParameterizedTest
    @CsvSource({"6h, SIX_HOURS", "24h, ONE_DAY", "7d, SEVEN_DAYS", "7D, SEVEN_DAYS", "' 24H ', ONE_DAY"})
    void acceptsKnownValuesIgnoringCaseAndSpaces(String value, MetricRange expected) {
        assertThat(MetricRange.fromValue(value)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"1h", "30d", "6", "SIX_HOURS", "6h; DROP TABLE metrics"})
    void rejectsUnknownValuesWithTheAllowedList(String value) {
        assertThatThrownBy(() -> MetricRange.fromValue(value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("range must be one of 6h, 24h, 7d");
    }

    @Test
    void bucketsMatchTheAgreedChartResolution() {
        assertThat(MetricRange.SIX_HOURS.getBucket()).isEqualTo(Duration.ofMinutes(1));
        assertThat(MetricRange.ONE_DAY.getBucket()).isEqualTo(Duration.ofMinutes(5));
        assertThat(MetricRange.SEVEN_DAYS.getBucket()).isEqualTo(Duration.ofMinutes(30));
    }

    @ParameterizedTest
    @EnumSource(MetricRange.class)
    void everyRangeGivesAChartOfAFewHundredPoints(MetricRange range) {
        long points = range.getLength().dividedBy(range.getBucket());

        assertThat(points).isBetween(200L, 400L);
        assertThat(range.getLength().toSeconds() % range.getBucket().toSeconds()).isZero();
    }
}
