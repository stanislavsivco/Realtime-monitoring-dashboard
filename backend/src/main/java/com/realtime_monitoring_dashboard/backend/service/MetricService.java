package com.realtime_monitoring_dashboard.backend.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.realtime_monitoring_dashboard.backend.dto.AggregatedMetricsDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDTO;
import com.realtime_monitoring_dashboard.backend.dto.IngestMetricRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricBucketDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricRange;
import com.realtime_monitoring_dashboard.backend.dto.MetricSummaryDTO;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.AlertType;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricBucketView;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class MetricService {

    private static final int OFFLINE_THRESHOLD_SECONDS = 30;
    private static final int DEFAULT_SUMMARY_DAYS = 7;

    private final MetricRepository metricRepository;
    private final DeviceRepository deviceRepository;
    private final AlertService alertService;
    private final SimpMessagingTemplate messagingTemplate;
    private final DeviceStatusCalculator statusCalculator;
    private final TransactionTemplate transactionTemplate;

    @Transactional
    public MetricDTO saveMetric(IngestMetricRequestDTO request) {
        Device device = deviceRepository.findByIdForUpdate(request.getDeviceId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Device not found with id: " + request.getDeviceId()));
        return persistMetric(device, request);
    }

    @EventListener
    @Transactional
    public void onThresholdUpdated(ThresholdUpdatedEvent event) {
        Optional<Device> device = deviceRepository.findByIdForUpdate(event.deviceId());
        if (device.isEmpty() || device.get().getStatus() == DeviceStatus.OFFLINE) {
            return;
        }

        Optional<Metric> latest = metricRepository.findTopByDeviceIdOrderByTimestampDesc(event.deviceId());
        LocalDateTime offlineLimit = LocalDateTime.now().minusSeconds(OFFLINE_THRESHOLD_SECONDS);
        if (latest.isEmpty() || latest.get().getTimestamp().isBefore(offlineLimit)) {
            return;
        }

        applyStatusAndAlerts(device.get(), latest.get());
    }

    private MetricDTO persistMetric(Device device, IngestMetricRequestDTO request) {
        Metric metric = Metric.builder()
                .device(device)
                .cpu(request.getCpu())
                .ram(request.getRam())
                .disk(request.getDisk())
                .latencyMs(request.getLatencyMs())
                .networkInMbps(request.getNetworkInMbps())
                .networkOutMbps(request.getNetworkOutMbps())
                .timestamp(LocalDateTime.now())
                .build();

        applyStatusAndAlerts(device, metric);

        Metric savedMetric = metricRepository.save(metric);
        MetricDTO savedDto = mapToDTO(savedMetric);

        messagingTemplate.convertAndSend("/topic/metrics", savedDto);

        return savedDto;
    }

    private void applyStatusAndAlerts(Device device, Metric metric) {
        DeviceStatus newStatus = statusCalculator.calculate(device, metric);
        DeviceStatus previousStatus = device.getStatus();
        boolean statusChanged = newStatus != previousStatus;

        if (statusChanged) {
            alertService.resolveActiveAlertsForDevice(device);
        }

        if (newStatus == DeviceStatus.CRITICAL) {
            alertService.createAlert(device, AlertType.LOAD, AlertSeverity.CRITICAL, buildAlertMessage(device, metric));
        } else if (newStatus == DeviceStatus.WARNING) {
            alertService.createAlert(device, AlertType.LOAD, AlertSeverity.WARNING, buildAlertMessage(device, metric));
        }

        device.setStatus(newStatus);
        Device savedDevice = deviceRepository.save(device);

        if (statusChanged) {
            messagingTemplate.convertAndSend("/topic/devices", mapDeviceToDTO(savedDevice));
        }
    }

    private String buildAlertMessage(Device device, Metric metric) {
        return String.format(
                "Load on %s: CPU %.1f%%, RAM %.1f%%, Disk %.1f%%, Latency %d ms",
                device.getName(),
                metric.getCpu() != null ? metric.getCpu() : 0.0,
                metric.getRam() != null ? metric.getRam() : 0.0,
                metric.getDisk() != null ? metric.getDisk() : 0.0,
                metric.getLatencyMs() != null ? metric.getLatencyMs() : 0);
    }

    @Scheduled(initialDelay = OFFLINE_THRESHOLD_SECONDS * 1000L, fixedRate = 10000)
    public void checkOfflineDevices() {
        List<Device> devices = deviceRepository.findAll();
        LocalDateTime threshold = LocalDateTime.now().minusSeconds(OFFLINE_THRESHOLD_SECONDS);

        for (Device device : devices) {
            if (device.getStatus() == DeviceStatus.OFFLINE) {
                continue;
            }

            try {
                transactionTemplate.executeWithoutResult(status -> checkDevice(device.getId(), threshold));
            } catch (RuntimeException ex) {
                log.error("Offline check failed for device {}", device.getId(), ex);
            }
        }
    }

    private void checkDevice(Long deviceId, LocalDateTime threshold) {
        Optional<Device> device = deviceRepository.findByIdForUpdate(deviceId);
        if (device.isEmpty() || device.get().getStatus() == DeviceStatus.OFFLINE) {
            return;
        }

        Optional<Metric> latest = metricRepository.findTopByDeviceIdOrderByTimestampDesc(deviceId);
        boolean isStale = latest.isEmpty() || latest.get().getTimestamp().isBefore(threshold);

        if (isStale) {
            markOffline(device.get(), latest.isPresent());
        }
    }

    private void markOffline(Device device, boolean hasReportedBefore) {
        alertService.resolveActiveAlertsForDevice(device);

        if (hasReportedBefore) {
            alertService.createAlert(device, AlertType.OFFLINE, AlertSeverity.CRITICAL, String.format(
                    "Device %s is offline: no metrics for over %d seconds",
                    device.getName(), OFFLINE_THRESHOLD_SECONDS));
        }

        device.setStatus(DeviceStatus.OFFLINE);
        deviceRepository.save(device);
        messagingTemplate.convertAndSend("/topic/devices", mapDeviceToDTO(device));
    }

    public MetricDTO getLatestMetricByDeviceId(Long deviceId) {
        Metric metric = metricRepository.findTopByDeviceIdOrderByTimestampDesc(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Device with ID " + deviceId + " does not have any metrics or does not exist"));
        return mapToDTO(metric);
    }

    public Page<MetricDTO> getMetricsByDeviceIdPaged(
            Long deviceId,
            LocalDateTime startDate,
            LocalDateTime endDate,
            Pageable pageable) {

        if (startDate != null && endDate != null) {
            validateInterval(startDate, endDate);
        }
        requireDevice(deviceId);
        return findMetrics(deviceId, startDate, endDate, pageable).map(this::mapToDTO);
    }

    private Page<Metric> findMetrics(Long deviceId, LocalDateTime startDate, LocalDateTime endDate, Pageable pageable) {
        if (startDate != null && endDate != null) {
            return metricRepository.findByDeviceIdAndTimestampBetween(deviceId, startDate, endDate, pageable);
        }
        if (startDate != null) {
            return metricRepository.findByDeviceIdAndTimestampGreaterThanEqual(deviceId, startDate, pageable);
        }
        if (endDate != null) {
            return metricRepository.findByDeviceIdAndTimestampLessThanEqual(deviceId, endDate, pageable);
        }
        return metricRepository.findByDeviceId(deviceId, pageable);
    }

    public MetricSummaryDTO getMetricSummary(Long deviceId, LocalDateTime startDate, LocalDateTime endDate) {
        LocalDateTime end = endDate != null ? endDate : LocalDateTime.now();
        LocalDateTime start = startDate != null ? startDate : end.minusDays(DEFAULT_SUMMARY_DAYS);
        validateInterval(start, end);
        requireDevice(deviceId);

        return metricRepository.getMetricSummary(deviceId, start, end);
    }

    public AggregatedMetricsDTO getAggregatedMetrics(Long deviceId, MetricRange range) {
        requireDevice(deviceId);
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minus(range.getLength());
        long bucketSeconds = range.getBucket().toSeconds();

        List<MetricBucketDTO> buckets = metricRepository
                .findAggregatedMetrics(deviceId, bucketSeconds + " seconds", from, to)
                .stream()
                .map(this::mapBucketToDTO)
                .toList();

        return AggregatedMetricsDTO.builder()
                .deviceId(deviceId)
                .range(range.getValue())
                .bucketSeconds(bucketSeconds)
                .from(toInstant(from))
                .to(toInstant(to))
                .buckets(buckets)
                .build();
    }

    private void requireDevice(Long deviceId) {
        if (!deviceRepository.existsById(deviceId)) {
            throw new ResourceNotFoundException("Device with ID " + deviceId + " does not exist");
        }
    }

    private void validateInterval(LocalDateTime startDate, LocalDateTime endDate) {
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("startDate must not be after endDate");
        }
    }

    private MetricDTO mapToDTO(Metric metric) {
        return MetricDTO.builder()
                .id(metric.getId())
                .deviceId(metric.getDevice().getId())
                .timestamp(toInstant(metric.getTimestamp()))
                .disk(metric.getDisk())
                .ram(metric.getRam())
                .cpu(metric.getCpu())
                .latencyMs(metric.getLatencyMs())
                .networkInMbps(metric.getNetworkInMbps())
                .networkOutMbps(metric.getNetworkOutMbps())
                .build();
    }

    private MetricBucketDTO mapBucketToDTO(MetricBucketView bucket) {
        return MetricBucketDTO.builder()
                .timestamp(toInstant(bucket.getBucketStart()))
                .samples(bucket.getSamples())
                .avgCpu(round2(bucket.getAvgCpu()))
                .minCpu(round2(bucket.getMinCpu()))
                .maxCpu(round2(bucket.getMaxCpu()))
                .avgRam(round2(bucket.getAvgRam()))
                .minRam(round2(bucket.getMinRam()))
                .maxRam(round2(bucket.getMaxRam()))
                .avgDisk(round2(bucket.getAvgDisk()))
                .minDisk(round2(bucket.getMinDisk()))
                .maxDisk(round2(bucket.getMaxDisk()))
                .avgLatencyMs(round2(bucket.getAvgLatencyMs()))
                .minLatencyMs(round2(bucket.getMinLatencyMs()))
                .maxLatencyMs(round2(bucket.getMaxLatencyMs()))
                .avgNetworkInMbps(round2(bucket.getAvgNetworkInMbps()))
                .minNetworkInMbps(round2(bucket.getMinNetworkInMbps()))
                .maxNetworkInMbps(round2(bucket.getMaxNetworkInMbps()))
                .avgNetworkOutMbps(round2(bucket.getAvgNetworkOutMbps()))
                .minNetworkOutMbps(round2(bucket.getMinNetworkOutMbps()))
                .maxNetworkOutMbps(round2(bucket.getMaxNetworkOutMbps()))
                .build();
    }

    private static Double round2(Double value) {
        return value == null ? null : Math.round(value * 100.0) / 100.0;
    }

    private static Instant toInstant(LocalDateTime time) {
        return time.atZone(ZoneId.systemDefault()).toInstant();
    }

    private DeviceDTO mapDeviceToDTO(Device device) {
        return DeviceDTO.builder()
                .id(device.getId())
                .name(device.getName())
                .type(device.getType())
                .location(device.getLocation())
                .status(device.getStatus())
                .simulated(device.isSimulated())
                .build();
    }
}
