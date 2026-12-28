package com.realtime_monitoring_dashboard.backend.service;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import com.realtime_monitoring_dashboard.backend.dto.IngestMetricRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricDTO;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.repository.AlertRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

@SpringBootTest(properties = {
        "jwt.secret=device-row-lock-jwt-secret-that-is-long-enough",
        "agent.api-key=device-row-lock-agent-key-that-is-long-enough",
        "admin.password="
})
class DeviceRowLockIntegrationTest {

    private static final long BLOCKED_MILLIS = 700;
    private static final long WAIT_SECONDS = 10;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private MetricService metricService;
    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private MetricRepository metricRepository;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private TransactionTemplate transactionTemplate;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private Device device;

    @BeforeEach
    void setUp() {
        alertRepository.deleteAll();
        metricRepository.deleteAll();
        deviceRepository.deleteAll();

        device = deviceRepository.save(Device.builder()
                .name("Lock-Server").type("Server").location("DC1").status(DeviceStatus.ONLINE).simulated(false).build());
        metricRepository.save(metric(device, LocalDateTime.now().minusMinutes(2)));
    }

    @AfterEach
    void stopThreads() {
        executor.shutdownNow();
    }

    private static Metric metric(Device device, LocalDateTime timestamp) {
        return Metric.builder().device(device).timestamp(timestamp).cpu(10.0).ram(10.0).disk(10.0).build();
    }

    private Future<?> lockDevice(CountDownLatch locked, CountDownLatch release, boolean saveFreshMetric) {
        return executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
            Device lockedDevice = deviceRepository.findByIdForUpdate(device.getId()).orElseThrow();
            if (saveFreshMetric) {
                metricRepository.save(metric(lockedDevice, LocalDateTime.now()));
            }
            locked.countDown();
            awaitQuietly(release);
        }));
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(WAIT_SECONDS, SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private DeviceStatus storedStatus() {
        return deviceRepository.findById(device.getId()).orElseThrow().getStatus();
    }

    @Test
    void offlineCheckWaitsForAMetricBeingSavedAndKeepsTheDeviceOnline() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> ingest = lockDevice(locked, release, true);
        assertThat(locked.await(WAIT_SECONDS, SECONDS)).isTrue();

        Future<?> offlineCheck = executor.submit(metricService::checkOfflineDevices);

        assertThatThrownBy(() -> offlineCheck.get(BLOCKED_MILLIS, MILLISECONDS)).isInstanceOf(TimeoutException.class);
        release.countDown();
        ingest.get(WAIT_SECONDS, SECONDS);
        offlineCheck.get(WAIT_SECONDS, SECONDS);

        assertThat(storedStatus()).isEqualTo(DeviceStatus.ONLINE);
        assertThat(alertRepository.count()).isZero();
    }

    @Test
    void offlineCheckStillMarksTheDeviceOfflineWhenNoMetricArrives() {
        metricService.checkOfflineDevices();

        assertThat(storedStatus()).isEqualTo(DeviceStatus.OFFLINE);
        assertThat(alertRepository.count()).isEqualTo(1);
    }

    @Test
    void ingestWaitsWhileAnotherTransactionHoldsTheDevice() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = lockDevice(locked, release, false);
        assertThat(locked.await(WAIT_SECONDS, SECONDS)).isTrue();

        Future<MetricDTO> ingest = executor.submit(() -> metricService.saveMetric(IngestMetricRequestDTO.builder()
                .deviceId(device.getId()).cpu(20.0).ram(20.0).disk(20.0).build()));

        assertThatThrownBy(() -> ingest.get(BLOCKED_MILLIS, MILLISECONDS)).isInstanceOf(TimeoutException.class);
        release.countDown();
        holder.get(WAIT_SECONDS, SECONDS);

        assertThat(ingest.get(WAIT_SECONDS, SECONDS).getCpu()).isEqualTo(20.0);
        assertThat(metricRepository.count()).isEqualTo(2);
    }

    @Test
    void lockingQueryRefusesToRunOutsideATransaction() {
        assertThatThrownBy(() -> deviceRepository.findByIdForUpdate(device.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
