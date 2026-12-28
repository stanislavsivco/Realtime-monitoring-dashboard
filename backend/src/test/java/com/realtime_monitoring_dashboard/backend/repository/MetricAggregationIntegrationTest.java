package com.realtime_monitoring_dashboard.backend.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class MetricAggregationIntegrationTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 10, 21, 12, 0);
    private static final String MINUTE = "60 seconds";
    private static final String HALF_HOUR = "1800 seconds";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private MetricRepository metricRepository;
    @Autowired
    private TestEntityManager entityManager;

    private Device saveDevice(String name) {
        return deviceRepository.save(Device.builder()
                .name(name).type("Server").location("DC1").status(DeviceStatus.ONLINE).build());
    }

    private void saveMetric(Device device, LocalDateTime timestamp, double cpu, int latencyMs, Double networkIn) {
        metricRepository.save(Metric.builder()
                .device(device).timestamp(timestamp).cpu(cpu).ram(cpu + 10).disk(40.0).latencyMs(latencyMs)
                .networkInMbps(networkIn).networkOutMbps(networkIn == null ? null : networkIn / 2).build());
    }

    private List<MetricBucketView> aggregate(Device device, String bucket, LocalDateTime from, LocalDateTime to) {
        entityManager.flush();
        return metricRepository.findAggregatedMetrics(device.getId(), bucket, from, to);
    }

    @Test
    void metricsOfTheSameMinuteFallIntoOneBucketWithAverageMinimumAndMaximum() {
        Device device = saveDevice("agg-1");
        saveMetric(device, BASE.plusSeconds(10), 10.0, 10, 100.0);
        saveMetric(device, BASE.plusSeconds(40), 30.0, 31, 200.0);
        saveMetric(device, BASE.plusSeconds(70), 50.0, 50, 300.0);

        List<MetricBucketView> buckets = aggregate(device, MINUTE, BASE, BASE.plusHours(1));

        assertThat(buckets).hasSize(2);
        MetricBucketView first = buckets.get(0);
        assertThat(first.getBucketStart()).isEqualTo(BASE);
        assertThat(first.getSamples()).isEqualTo(2L);
        assertThat(first.getAvgCpu()).isEqualTo(20.0);
        assertThat(first.getMinCpu()).isEqualTo(10.0);
        assertThat(first.getMaxCpu()).isEqualTo(30.0);
        assertThat(first.getAvgRam()).isEqualTo(30.0);
        assertThat(first.getAvgDisk()).isEqualTo(40.0);
        assertThat(first.getAvgLatencyMs()).isEqualTo(20.5);
        assertThat(first.getMinLatencyMs()).isEqualTo(10.0);
        assertThat(first.getMaxLatencyMs()).isEqualTo(31.0);
        assertThat(first.getAvgNetworkInMbps()).isEqualTo(150.0);
        assertThat(first.getMaxNetworkOutMbps()).isEqualTo(100.0);
        assertThat(buckets.get(1).getBucketStart()).isEqualTo(BASE.plusMinutes(1));
        assertThat(buckets.get(1).getSamples()).isEqualTo(1L);
        assertThat(buckets.get(1).getAvgCpu()).isEqualTo(50.0);
    }

    @Test
    void biggerBucketJoinsTheMetricsAndBucketsStartOnRoundTimes() {
        Device device = saveDevice("agg-2");
        saveMetric(device, BASE.plusMinutes(31), 10.0, 10, 100.0);
        saveMetric(device, BASE.plusMinutes(45), 20.0, 20, 100.0);
        saveMetric(device, BASE.plusMinutes(59), 60.0, 30, 100.0);

        List<MetricBucketView> buckets = aggregate(device, HALF_HOUR, BASE, BASE.plusHours(1));

        assertThat(buckets).hasSize(1);
        assertThat(buckets.get(0).getBucketStart()).isEqualTo(BASE.plusMinutes(30));
        assertThat(buckets.get(0).getSamples()).isEqualTo(3L);
        assertThat(buckets.get(0).getAvgCpu()).isEqualTo(30.0);
    }

    @Test
    void bucketsAreOrderedFromOldestAndEmptyMinutesAreLeftOut() {
        Device device = saveDevice("agg-3");
        saveMetric(device, BASE.plusMinutes(10), 30.0, 10, 100.0);
        saveMetric(device, BASE.plusMinutes(2), 20.0, 10, 100.0);
        saveMetric(device, BASE, 10.0, 10, 100.0);

        List<MetricBucketView> buckets = aggregate(device, MINUTE, BASE, BASE.plusHours(1));

        assertThat(buckets).extracting(MetricBucketView::getBucketStart)
                .containsExactly(BASE, BASE.plusMinutes(2), BASE.plusMinutes(10));
    }

    @Test
    void onlyMetricsInsideTheWindowAreCounted() {
        Device device = saveDevice("agg-4");
        saveMetric(device, BASE.minusSeconds(1), 99.0, 10, 100.0);
        saveMetric(device, BASE, 10.0, 10, 100.0);
        saveMetric(device, BASE.plusHours(1), 20.0, 10, 100.0);
        saveMetric(device, BASE.plusHours(1).plusSeconds(1), 99.0, 10, 100.0);

        List<MetricBucketView> buckets = aggregate(device, MINUTE, BASE, BASE.plusHours(1));

        assertThat(buckets).hasSize(2);
        assertThat(buckets).extracting(MetricBucketView::getMaxCpu).containsExactly(10.0, 20.0);
    }

    @Test
    void metricsOfOtherDevicesAreIgnored() {
        Device device = saveDevice("agg-5");
        Device other = saveDevice("agg-other");
        saveMetric(device, BASE.plusSeconds(5), 10.0, 10, 100.0);
        saveMetric(other, BASE.plusSeconds(6), 90.0, 90, 900.0);

        List<MetricBucketView> buckets = aggregate(device, MINUTE, BASE, BASE.plusHours(1));

        assertThat(buckets).hasSize(1);
        assertThat(buckets.get(0).getSamples()).isEqualTo(1L);
        assertThat(buckets.get(0).getMaxCpu()).isEqualTo(10.0);
    }

    @Test
    void missingNetworkValuesGiveNullInsteadOfZero() {
        Device device = saveDevice("agg-6");
        saveMetric(device, BASE.plusSeconds(5), 10.0, 10, null);

        List<MetricBucketView> buckets = aggregate(device, MINUTE, BASE, BASE.plusHours(1));

        assertThat(buckets.get(0).getAvgNetworkInMbps()).isNull();
        assertThat(buckets.get(0).getMaxNetworkOutMbps()).isNull();
        assertThat(buckets.get(0).getAvgCpu()).isEqualTo(10.0);
    }

    @Test
    void deviceWithoutMetricsInTheWindowGivesAnEmptyList() {
        Device device = saveDevice("agg-7");
        saveMetric(device, BASE.minusDays(2), 10.0, 10, 100.0);

        assertThat(aggregate(device, MINUTE, BASE, BASE.plusHours(1))).isEmpty();
    }
}
