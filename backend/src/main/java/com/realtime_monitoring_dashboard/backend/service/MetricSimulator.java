package com.realtime_monitoring_dashboard.backend.service;

import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.realtime_monitoring_dashboard.backend.dto.IngestMetricRequestDTO;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;

@Component
@ConditionalOnProperty(name = "simulation.enabled", havingValue = "true")
public class MetricSimulator {

    static final double CPU_MIN = 10.0;
    static final double CPU_MAX = 95.0;
    static final double CPU_STEP = 5.0;
    static final double RAM_MIN = 20.0;
    static final double RAM_MAX = 95.0;
    static final double RAM_STEP = 2.0;
    static final double DISK_MIN = 10.0;
    static final double DISK_MAX = 95.0;
    static final double DISK_STEP = 0.1;
    static final int LATENCY_MIN = 5;
    static final int LATENCY_MAX = 150;
    static final int LATENCY_STEP = 10;
    static final double NETWORK_MAX = 500.0;
    static final double NETWORK_STEP = 30.0;
    static final double SPIKE_PROBABILITY = 0.02;
    static final int SPIKE_LENGTH = 3;
    static final double SPIKE_MIN = 80.0;
    static final double SPIKE_MAX = 95.0;

    private final DeviceRepository deviceRepository;
    private final MetricService metricService;
    private final Random values;
    private final Random spikeChance;
    private final Map<Long, Sample> lastSamples = new ConcurrentHashMap<>();
    private final Map<Long, Spike> spikes = new ConcurrentHashMap<>();

    record Sample(double cpu, double ram, double disk, int latencyMs, double networkInMbps, double networkOutMbps) {

        Sample withCpu(double value) {
            return new Sample(value, ram, disk, latencyMs, networkInMbps, networkOutMbps);
        }

        Sample withRam(double value) {
            return new Sample(cpu, value, disk, latencyMs, networkInMbps, networkOutMbps);
        }
    }

    private record Spike(boolean onCpu, double value, int measurementsLeft) {
    }

    @Autowired
    public MetricSimulator(DeviceRepository deviceRepository, MetricService metricService) {
        this(deviceRepository, metricService, new Random(), new Random());
    }

    MetricSimulator(DeviceRepository deviceRepository, MetricService metricService, Random values, Random spikeChance) {
        this.deviceRepository = deviceRepository;
        this.metricService = metricService;
        this.values = values;
        this.spikeChance = spikeChance;
    }

    @Scheduled(fixedRate = 10000)
    public void generateMetrics() {
        Set<Long> simulatedIds = new HashSet<>();
        for (Device device : deviceRepository.findBySimulatedTrue()) {
            Long id = device.getId();
            simulatedIds.add(id);
            Sample sample = lastSamples.compute(id, (key, previous) -> previous == null ? firstSample() : nextSample(previous));
            metricService.saveMetric(toRequest(id, withSpike(id, sample)));
        }
        lastSamples.keySet().retainAll(simulatedIds);
        spikes.keySet().retainAll(simulatedIds);
    }

    int trackedDevices() {
        return lastSamples.size();
    }

    private Sample firstSample() {
        return new Sample(
                round2(between(CPU_MIN, CPU_MAX)),
                round2(between(RAM_MIN, RAM_MAX)),
                round2(between(DISK_MIN, DISK_MAX)),
                LATENCY_MIN + values.nextInt(LATENCY_MAX - LATENCY_MIN + 1),
                round2(between(0, NETWORK_MAX)),
                round2(between(0, NETWORK_MAX)));
    }

    private Sample nextSample(Sample previous) {
        return new Sample(
                walk(previous.cpu(), CPU_STEP, CPU_MIN, CPU_MAX),
                walk(previous.ram(), RAM_STEP, RAM_MIN, RAM_MAX),
                walk(previous.disk(), DISK_STEP, DISK_MIN, DISK_MAX),
                (int) Math.round(walk(previous.latencyMs(), LATENCY_STEP, LATENCY_MIN, LATENCY_MAX)),
                walk(previous.networkInMbps(), NETWORK_STEP, 0, NETWORK_MAX),
                walk(previous.networkOutMbps(), NETWORK_STEP, 0, NETWORK_MAX));
    }

    private Sample withSpike(Long id, Sample sample) {
        Spike spike = spikes.get(id);
        if (spike == null && spikeChance.nextDouble() < SPIKE_PROBABILITY) {
            spike = new Spike(spikeChance.nextBoolean(),
                    round2(SPIKE_MIN + spikeChance.nextDouble() * (SPIKE_MAX - SPIKE_MIN)), SPIKE_LENGTH);
        }
        if (spike == null) {
            return sample;
        }

        if (spike.measurementsLeft() > 1) {
            spikes.put(id, new Spike(spike.onCpu(), spike.value(), spike.measurementsLeft() - 1));
        } else {
            spikes.remove(id);
        }

        return spike.onCpu()
                ? sample.withCpu(Math.max(sample.cpu(), spike.value()))
                : sample.withRam(Math.max(sample.ram(), spike.value()));
    }

    private double walk(double value, double step, double min, double max) {
        double moved = value + (values.nextDouble() * 2 - 1) * step;
        return round2(Math.min(max, Math.max(min, moved)));
    }

    private double between(double min, double max) {
        return min + values.nextDouble() * (max - min);
    }

    private static IngestMetricRequestDTO toRequest(Long deviceId, Sample sample) {
        return IngestMetricRequestDTO.builder()
                .deviceId(deviceId)
                .cpu(sample.cpu())
                .ram(sample.ram())
                .disk(sample.disk())
                .latencyMs(sample.latencyMs())
                .networkInMbps(sample.networkInMbps())
                .networkOutMbps(sample.networkOutMbps())
                .build();
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
