package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.realtime_monitoring_dashboard.backend.dto.IngestMetricRequestDTO;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;

class MetricSimulatorTest {

    private static final double ROUNDING = 0.011;

    private final DeviceRepository deviceRepository = mock(DeviceRepository.class);
    private final MetricService metricService = mock(MetricService.class);

    private static final class ScriptedRandom extends Random {
        private final Deque<Double> doubles;
        private final double otherwise;
        private final boolean onCpu;

        ScriptedRandom(double otherwise, boolean onCpu, Double... doubles) {
            this.doubles = new ArrayDeque<>(List.of(doubles));
            this.otherwise = otherwise;
            this.onCpu = onCpu;
        }

        @Override
        public double nextDouble() {
            return doubles.isEmpty() ? otherwise : doubles.poll();
        }

        @Override
        public boolean nextBoolean() {
            return onCpu;
        }
    }

    private static Random neverSpikes() {
        return new ScriptedRandom(0.99, true);
    }

    private static Device device(Long id) {
        return Device.builder().id(id).name("Simulated-" + id).type("Server").location("DC1").simulated(true).build();
    }

    private MetricSimulator simulator(long seed, Random spikeChance) {
        return new MetricSimulator(deviceRepository, metricService, new Random(seed), spikeChance);
    }

    private List<IngestMetricRequestDTO> run(MetricSimulator simulator, int measurements) {
        return run(simulator, measurements, 1);
    }

    private List<IngestMetricRequestDTO> run(MetricSimulator simulator, int measurements, int devices) {
        for (int i = 0; i < measurements; i++) {
            simulator.generateMetrics();
        }
        ArgumentCaptor<IngestMetricRequestDTO> captor = ArgumentCaptor.forClass(IngestMetricRequestDTO.class);
        verify(metricService, times(measurements * devices)).saveMetric(captor.capture());
        return captor.getAllValues();
    }

    private static void assertInRanges(IngestMetricRequestDTO request) {
        assertThat(request.getCpu()).isBetween(10.0, 95.0);
        assertThat(request.getRam()).isBetween(20.0, 95.0);
        assertThat(request.getDisk()).isBetween(10.0, 95.0);
        assertThat(request.getLatencyMs()).isBetween(5, 150);
        assertThat(request.getNetworkInMbps()).isBetween(0.0, 500.0);
        assertThat(request.getNetworkOutMbps()).isBetween(0.0, 500.0);
    }

    @Test
    void doesNothingWhenNoSimulatedDevicesExist() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of());

        simulator(1, neverSpikes()).generateMetrics();

        verify(metricService, never()).saveMetric(any(IngestMetricRequestDTO.class));
    }

    @Test
    void loadsOnlySimulatedDevicesSoRealDevicesAreNeverTouched() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));

        simulator(1, neverSpikes()).generateMetrics();

        verify(deviceRepository).findBySimulatedTrue();
        verify(deviceRepository, never()).findAll();
    }

    @Test
    void firstMetricOfEveryDeviceIsInTheOriginalRanges() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L), device(2L)));

        simulator(7, neverSpikes()).generateMetrics();

        ArgumentCaptor<IngestMetricRequestDTO> captor = ArgumentCaptor.forClass(IngestMetricRequestDTO.class);
        verify(metricService, times(2)).saveMetric(captor.capture());
        assertThat(captor.getAllValues()).extracting(IngestMetricRequestDTO::getDeviceId).containsExactly(1L, 2L);
        captor.getAllValues().forEach(MetricSimulatorTest::assertInRanges);
    }

    @Test
    void nextMetricsMoveOnlyBySmallStepsAndStayInRanges() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));

        List<IngestMetricRequestDTO> metrics = run(simulator(42, neverSpikes()), 500);

        metrics.forEach(MetricSimulatorTest::assertInRanges);
        for (int i = 1; i < metrics.size(); i++) {
            IngestMetricRequestDTO previous = metrics.get(i - 1);
            IngestMetricRequestDTO current = metrics.get(i);
            assertThat(current.getCpu()).isCloseTo(previous.getCpu(), within(5.0 + ROUNDING));
            assertThat(current.getRam()).isCloseTo(previous.getRam(), within(2.0 + ROUNDING));
            assertThat(current.getDisk()).isCloseTo(previous.getDisk(), within(0.1 + ROUNDING));
            assertThat(Math.abs(current.getLatencyMs() - previous.getLatencyMs())).isLessThanOrEqualTo(10);
            assertThat(current.getNetworkInMbps()).isCloseTo(previous.getNetworkInMbps(), within(30.0 + ROUNDING));
            assertThat(current.getNetworkOutMbps()).isCloseTo(previous.getNetworkOutMbps(), within(30.0 + ROUNDING));
        }
    }

    @Test
    void valuesReallyChangeOverTime() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));

        List<IngestMetricRequestDTO> metrics = run(simulator(3, neverSpikes()), 100);

        assertThat(metrics.stream().map(IngestMetricRequestDTO::getCpu).distinct().count()).isGreaterThan(80);
        assertThat(metrics.get(99).getDisk()).isCloseTo(metrics.get(0).getDisk(), within(100 * 0.1 + ROUNDING));
    }

    @Test
    void eachDeviceHasItsOwnHistory() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L), device(2L)));

        List<IngestMetricRequestDTO> metrics = run(simulator(11, neverSpikes()), 50, 2);

        for (long id : List.of(1L, 2L)) {
            List<IngestMetricRequestDTO> ofDevice = metrics.stream().filter(m -> m.getDeviceId() == id).toList();
            for (int i = 1; i < ofDevice.size(); i++) {
                assertThat(ofDevice.get(i).getDisk()).isCloseTo(ofDevice.get(i - 1).getDisk(), within(0.1 + ROUNDING));
            }
        }
    }

    @Test
    void spikeRaisesCpuAboveTheWarningLimitForThreeMeasurementsAndThenEnds() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));
        List<IngestMetricRequestDTO> normal = run(simulator(5, neverSpikes()), 5);

        clearInvocations(metricService);
        List<IngestMetricRequestDTO> withSpike = run(simulator(5, new ScriptedRandom(0.99, true, 0.0, 0.5)), 5);

        for (int i = 0; i < 3; i++) {
            assertThat(withSpike.get(i).getCpu()).isEqualTo(Math.max(normal.get(i).getCpu(), 87.5));
            assertThat(withSpike.get(i).getRam()).isEqualTo(normal.get(i).getRam());
        }
        for (int i = 3; i < 5; i++) {
            assertThat(withSpike.get(i).getCpu()).isEqualTo(normal.get(i).getCpu());
        }
        for (int i = 0; i < 5; i++) {
            assertThat(withSpike.get(i).getDisk()).isEqualTo(normal.get(i).getDisk());
        }
    }

    @Test
    void spikeCanHitRamInsteadOfCpu() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));

        List<IngestMetricRequestDTO> metrics = run(simulator(5, new ScriptedRandom(0.99, false, 0.0, 1.0)), 1);

        assertThat(metrics.get(0).getRam()).isEqualTo(95.0);
    }

    @Test
    void spikeValuesStayInTheOriginalRangesAndAboveWarning() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));

        List<IngestMetricRequestDTO> metrics = run(simulator(9, new ScriptedRandom(0.0, true)), 30);

        metrics.forEach(MetricSimulatorTest::assertInRanges);
        assertThat(metrics).allSatisfy(m -> assertThat(m.getCpu()).isGreaterThanOrEqualTo(80.0));
    }

    @Test
    void spikesAreRareButDoHappen() {
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));

        List<IngestMetricRequestDTO> metrics = run(simulator(2026, new Random(2026)), 5_000);

        int jumps = 0;
        for (int i = 1; i < metrics.size(); i++) {
            boolean cpuJump = metrics.get(i).getCpu() - metrics.get(i - 1).getCpu() > 5.0 + ROUNDING;
            boolean ramJump = metrics.get(i).getRam() - metrics.get(i - 1).getRam() > 2.0 + ROUNDING;
            if (cpuJump || ramJump) {
                jumps++;
            }
        }
        assertThat(jumps).isBetween(30, 160);
    }

    @Test
    void forgetsDevicesThatAreNoLongerSimulated() {
        MetricSimulator simulator = simulator(1, neverSpikes());
        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L), device(2L)));
        simulator.generateMetrics();
        assertThat(simulator.trackedDevices()).isEqualTo(2);

        when(deviceRepository.findBySimulatedTrue()).thenReturn(List.of(device(1L)));
        simulator.generateMetrics();

        assertThat(simulator.trackedDevices()).isEqualTo(1);
    }
}
