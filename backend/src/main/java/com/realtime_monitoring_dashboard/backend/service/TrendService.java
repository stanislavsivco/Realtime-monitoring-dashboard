package com.realtime_monitoring_dashboard.backend.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.realtime_monitoring_dashboard.backend.dto.DeviceForecastDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricTrendDTO;
import com.realtime_monitoring_dashboard.backend.dto.TrendStatus;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.model.Threshold;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricTrendView;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class TrendService {

    static final long MIN_SAMPLES = 30;
    static final double MIN_R2 = 0.6;
    static final Duration MAX_DATA_AGE = Duration.ofMinutes(5);

    private final MetricRepository metricRepository;
    private final DeviceRepository deviceRepository;
    private final ThresholdService thresholdService;
    private final AlertService alertService;

    record TrendFit(long samples, Double slope, Double intercept, Double r2, Double firstX, Double lastX) {
    }

    public DeviceForecastDTO getForecast(Long deviceId) {
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException("Device with ID " + deviceId + " does not exist"));
        return forecast(device, LocalDateTime.now());
    }

    @Scheduled(initialDelay = 120_000, fixedRate = 600_000)
    public void checkTrends() {
        LocalDateTime now = LocalDateTime.now();
        for (Device device : deviceRepository.findAll()) {
            try {
                checkDevice(device, now);
            } catch (RuntimeException ex) {
                log.error("Trend check failed for device {}", device.getId(), ex);
            }
        }
    }

    private void checkDevice(Device device, LocalDateTime now) {
        if (device.getStatus() == DeviceStatus.OFFLINE) {
            for (TrendMetric metric : TrendMetric.values()) {
                alertService.resolveActiveAlerts(device, metric.getAlertType());
            }
            return;
        }

        DeviceForecastDTO forecast = forecast(device, now);
        warnOrResolve(device, TrendMetric.DISK, forecast.getDisk());
        warnOrResolve(device, TrendMetric.RAM, forecast.getRam());
    }

    private void warnOrResolve(Device device, TrendMetric metric, MetricTrendDTO trend) {
        if (trend.getStatus() != TrendStatus.RISING) {
            alertService.resolveActiveAlerts(device, metric.getAlertType());
            return;
        }
        if (trend.getHoursUntilLimit() <= metric.getWarnWithin().toHours()) {
            alertService.createAlert(device, metric.getAlertType(), AlertSeverity.WARNING,
                    warningMessage(device, metric, trend));
        }
    }

    DeviceForecastDTO forecast(Device device, LocalDateTime now) {
        Threshold threshold = thresholdService.getEffectiveThreshold(device.getId());
        LocalDateTime diskFrom = now.minus(TrendMetric.DISK.getWindow());
        LocalDateTime ramFrom = now.minus(TrendMetric.RAM.getWindow());
        LocalDateTime base = diskFrom.isBefore(ramFrom) ? diskFrom : ramFrom;

        MetricTrendView view = metricRepository.findTrend(device.getId(), base, diskFrom, ramFrom, now);
        Optional<Metric> latest = metricRepository.findTopByDeviceIdOrderByTimestampDesc(device.getId());

        TrendFit diskFit = new TrendFit(count(view.getDiskSamples()), view.getDiskSlope(), view.getDiskIntercept(),
                view.getDiskR2(), view.getDiskFirst(), view.getDiskLast());
        TrendFit ramFit = new TrendFit(count(view.getRamSamples()), view.getRamSlope(), view.getRamIntercept(),
                view.getRamR2(), view.getRamFirst(), view.getRamLast());

        return DeviceForecastDTO.builder()
                .deviceId(device.getId())
                .calculatedAt(toInstant(now))
                .disk(evaluate(TrendMetric.DISK, diskFit, latest.map(Metric::getDisk).orElse(null),
                        threshold.getDiskCritical(), base, now))
                .ram(evaluate(TrendMetric.RAM, ramFit, latest.map(Metric::getRam).orElse(null),
                        threshold.getRamCritical(), base, now))
                .build();
    }

    static MetricTrendDTO evaluate(TrendMetric metric, TrendFit fit, Double current, double limit,
            LocalDateTime base, LocalDateTime now) {
        MetricTrendDTO.MetricTrendDTOBuilder result = MetricTrendDTO.builder()
                .currentValue(current)
                .limit(limit)
                .samples(fit.samples());

        double nowX = Duration.between(base, now).toMillis() / 1000.0;
        if (!hasEnoughData(metric, fit, current, nowX)) {
            return result.status(TrendStatus.NOT_ENOUGH_DATA).build();
        }

        result.ratePerHour(round(fit.slope() * 3600, 100)).r2(fit.r2() == null ? null : round(fit.r2(), 100));
        if (current >= limit) {
            return result.status(TrendStatus.OVER_LIMIT).build();
        }
        if (fit.slope() <= 0 || fit.r2() == null || fit.r2() < MIN_R2) {
            return result.status(TrendStatus.STABLE).build();
        }

        double reachesLimitX = (limit - fit.intercept()) / fit.slope();
        double hours = Math.max(0, (reachesLimitX - nowX) / 3600);
        if (hours > metric.getHorizon().toHours()) {
            return result.status(TrendStatus.STABLE).build();
        }

        return result.status(TrendStatus.RISING)
                .hoursUntilLimit(round(hours, 10))
                .reachesLimitAt(toInstant(now.plusSeconds(Math.round(hours * 3600))))
                .build();
    }

    private static boolean hasEnoughData(TrendMetric metric, TrendFit fit, Double current, double nowX) {
        if (current == null || fit.slope() == null || fit.intercept() == null
                || fit.firstX() == null || fit.lastX() == null || fit.samples() < MIN_SAMPLES) {
            return false;
        }
        boolean coversHalfTheWindow = fit.lastX() - fit.firstX() >= metric.getWindow().toSeconds() / 2.0;
        boolean isFresh = nowX - fit.lastX() <= MAX_DATA_AGE.toSeconds();
        return coversHalfTheWindow && isFresh;
    }

    static String warningMessage(Device device, TrendMetric metric, MetricTrendDTO trend) {
        return String.format(Locale.ROOT, "%s on %s will reach %s %% in %s (rising %.2f %% per hour)",
                metric.getLabel(), device.getName(), formatPercent(trend.getLimit()),
                describeHours(trend.getHoursUntilLimit()), trend.getRatePerHour());
    }

    static String describeHours(double hours) {
        if (hours < 1) {
            return "less than an hour";
        }
        if (hours < 48) {
            long rounded = Math.round(hours);
            return "about " + rounded + (rounded == 1 ? " hour" : " hours");
        }
        return "about " + Math.round(hours / 24) + " days";
    }

    private static String formatPercent(double value) {
        return value == Math.rint(value)
                ? String.format(Locale.ROOT, "%.0f", value)
                : String.format(Locale.ROOT, "%.1f", value);
    }

    private static long count(Long samples) {
        return samples == null ? 0 : samples;
    }

    private static double round(double value, double scale) {
        return Math.round(value * scale) / scale;
    }

    private static Instant toInstant(LocalDateTime time) {
        return time.atZone(ZoneId.systemDefault()).toInstant();
    }
}
