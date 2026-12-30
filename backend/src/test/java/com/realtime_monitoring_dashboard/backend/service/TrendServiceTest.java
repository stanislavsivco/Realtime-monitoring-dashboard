package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.realtime_monitoring_dashboard.backend.dto.MetricTrendDTO;
import com.realtime_monitoring_dashboard.backend.dto.TrendStatus;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.AlertType;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.model.Threshold;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricTrendView;
import com.realtime_monitoring_dashboard.backend.service.TrendService.TrendFit;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TrendServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 12, 0);
    private static final LocalDateTime BASE = NOW.minusHours(24);
    private static final double DAY = 86_400;
    private static final double PER_HOUR = 1.0 / 3600;

    @Mock
    private MetricRepository metricRepository;
    @Mock
    private DeviceRepository deviceRepository;
    @Mock
    private ThresholdService thresholdService;
    @Mock
    private AlertService alertService;

    @InjectMocks
    private TrendService trendService;

    private final Device device = Device.builder().id(1L).name("Server-1").status(DeviceStatus.ONLINE).build();

    @BeforeEach
    void setUp() {
        when(deviceRepository.findAll()).thenReturn(List.of(device));
        when(thresholdService.getEffectiveThreshold(anyLong()))
                .thenReturn(Threshold.builder().diskCritical(95.0).ramCritical(90.0).build());
    }

    private static TrendFit rising(double ratePerHour, double valueNow) {
        double slope = ratePerHour * PER_HOUR;
        return new TrendFit(144, slope, valueNow - slope * DAY, 0.98, 0.0, DAY - 10);
    }

    private static MetricTrendDTO disk(TrendFit fit, Double current) {
        return TrendService.evaluate(TrendMetric.DISK, fit, current, 95.0, BASE, NOW);
    }

    @Test
    void steadyRiseGivesTheTimeUntilTheLimit() {
        MetricTrendDTO trend = disk(rising(1.0, 70.0), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.RISING);
        assertThat(trend.getHoursUntilLimit()).isEqualTo(25.0);
        assertThat(trend.getReachesLimitAt()).isEqualTo(NOW.plusHours(25).atZone(ZoneId.systemDefault()).toInstant());
        assertThat(trend.getRatePerHour()).isEqualTo(1.0);
        assertThat(trend.getLimit()).isEqualTo(95.0);
        assertThat(trend.getSamples()).isEqualTo(144);
    }

    @Test
    void fewerThanThirtySamplesAreNotEnough() {
        TrendFit fit = rising(1.0, 70.0);

        MetricTrendDTO trend = disk(new TrendFit(29, fit.slope(), fit.intercept(), fit.r2(), fit.firstX(), fit.lastX()), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.NOT_ENOUGH_DATA);
        assertThat(trend.getHoursUntilLimit()).isNull();
    }

    @Test
    void dataCoveringLessThanHalfTheWindowIsNotEnough() {
        TrendFit fit = rising(1.0, 70.0);

        MetricTrendDTO trend = disk(new TrendFit(144, fit.slope(), fit.intercept(), fit.r2(), DAY - 40_000, fit.lastX()), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.NOT_ENOUGH_DATA);
    }

    @Test
    void oldDataWithoutRecentMetricsIsNotEnough() {
        TrendFit fit = rising(1.0, 70.0);

        MetricTrendDTO trend = disk(new TrendFit(144, fit.slope(), fit.intercept(), fit.r2(), 0.0, DAY - 600), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.NOT_ENOUGH_DATA);
    }

    @Test
    void noMetricsAtAllAreNotEnough() {
        MetricTrendDTO trend = disk(new TrendFit(0, null, null, null, null, null), null);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.NOT_ENOUGH_DATA);
        assertThat(trend.getSamples()).isZero();
    }

    @Test
    void fallingValueIsStable() {
        MetricTrendDTO trend = disk(rising(-0.5, 70.0), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.STABLE);
        assertThat(trend.getRatePerHour()).isEqualTo(-0.5);
    }

    @Test
    void noisyDataWithLowFitIsStable() {
        TrendFit fit = rising(1.0, 70.0);

        MetricTrendDTO trend = disk(new TrendFit(144, fit.slope(), fit.intercept(), 0.3, fit.firstX(), fit.lastX()), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.STABLE);
        assertThat(trend.getR2()).isEqualTo(0.3);
    }

    @Test
    void riseTooSlowToMatterWithinTheHorizonIsStable() {
        MetricTrendDTO trend = disk(rising(0.01, 70.0), 70.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.STABLE);
    }

    @Test
    void valueAlreadyOverTheLimitIsLeftToTheNormalAlert() {
        MetricTrendDTO trend = disk(rising(1.0, 96.0), 96.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.OVER_LIMIT);
        assertThat(trend.getHoursUntilLimit()).isNull();
    }

    @Test
    void lineAlreadyAboveTheLimitWhileTheLastValueIsBelowMeansNow() {
        MetricTrendDTO trend = disk(rising(1.0, 97.0), 94.0);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.RISING);
        assertThat(trend.getHoursUntilLimit()).isZero();
    }

    @Test
    void ramUsesItsOwnShorterWindow() {
        double slope = 10.0 * PER_HOUR;
        TrendFit fit = new TrendFit(180, slope, 60.0 - slope * DAY, 0.95, DAY - 10_800, DAY - 10);

        MetricTrendDTO trend = TrendService.evaluate(TrendMetric.RAM, fit, 60.0, 90.0, BASE, NOW);

        assertThat(trend.getStatus()).isEqualTo(TrendStatus.RISING);
        assertThat(trend.getHoursUntilLimit()).isEqualTo(3.0);
    }

    @ParameterizedTest
    @CsvSource({"0.4, less than an hour", "1, about 1 hour", "25.2, about 25 hours", "47.9, about 48 hours", "72, about 3 days"})
    void hoursAreDescribedForPeople(double hours, String expected) {
        assertThat(TrendService.describeHours(hours)).isEqualTo(expected);
    }

    @Test
    void warningMessageNamesTheDeviceLimitAndSpeed() {
        MetricTrendDTO trend = disk(rising(1.0, 70.0), 70.0);

        assertThat(TrendService.warningMessage(device, TrendMetric.DISK, trend))
                .isEqualTo("Disk on Server-1 will reach 95 % in about 25 hours (rising 1.00 % per hour)");
    }

    private void stubTrend(double diskRatePerHour, double diskNow, double ramRatePerHour, double ramNow) {
        MetricTrendView view = mock(MetricTrendView.class);
        double diskSlope = diskRatePerHour * PER_HOUR;
        double ramSlope = ramRatePerHour * PER_HOUR;
        when(view.getDiskSamples()).thenReturn(144L);
        when(view.getDiskSlope()).thenReturn(diskSlope);
        when(view.getDiskIntercept()).thenReturn(diskNow - diskSlope * DAY);
        when(view.getDiskR2()).thenReturn(0.98);
        when(view.getDiskFirst()).thenReturn(0.0);
        when(view.getDiskLast()).thenReturn(DAY - 5);
        when(view.getRamSamples()).thenReturn(180L);
        when(view.getRamSlope()).thenReturn(ramSlope);
        when(view.getRamIntercept()).thenReturn(ramNow - ramSlope * DAY);
        when(view.getRamR2()).thenReturn(0.98);
        when(view.getRamFirst()).thenReturn(DAY - 10_800);
        when(view.getRamLast()).thenReturn(DAY - 5);
        when(metricRepository.findTrend(eq(1L), any(), any(), any(), any())).thenReturn(view);
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L))
                .thenReturn(Optional.of(Metric.builder().disk(diskNow).ram(ramNow).build()));
    }

    @Test
    void diskFillingWithinAWeekCreatesATrendWarning() {
        stubTrend(1.0, 70.0, 0.0, 40.0);

        trendService.checkTrends();

        verify(alertService).createAlert(eq(device), eq(AlertType.DISK_TREND), eq(AlertSeverity.WARNING),
                startsWith("Disk on Server-1 will reach 95 % in about 25 hours"));
        verify(alertService).resolveActiveAlerts(device, AlertType.RAM_TREND);
    }

    @Test
    void ramRunningOutWithinTwoHoursCreatesATrendWarning() {
        stubTrend(0.0, 50.0, 20.0, 70.0);

        trendService.checkTrends();

        verify(alertService).createAlert(eq(device), eq(AlertType.RAM_TREND), eq(AlertSeverity.WARNING),
                startsWith("RAM on Server-1 will reach 90 % in about 1 hour"));
        verify(alertService).resolveActiveAlerts(device, AlertType.DISK_TREND);
    }

    @Test
    void riseThatIsFurtherThanAWeekAwayNeitherWarnsNorResolves() {
        stubTrend(0.1, 70.0, 0.0, 40.0);

        trendService.checkTrends();

        verify(alertService, never()).createAlert(any(), eq(AlertType.DISK_TREND), any(), anyString());
        verify(alertService, never()).resolveActiveAlerts(device, AlertType.DISK_TREND);
    }

    @Test
    void offlineDeviceGetsItsTrendWarningsResolvedWithoutCalculation() {
        device.setStatus(DeviceStatus.OFFLINE);

        trendService.checkTrends();

        verify(alertService).resolveActiveAlerts(device, AlertType.DISK_TREND);
        verify(alertService).resolveActiveAlerts(device, AlertType.RAM_TREND);
        verify(metricRepository, never()).findTrend(any(), any(), any(), any(), any());
    }

    @Test
    void oneFailingDeviceDoesNotStopTheOthers() {
        Device broken = Device.builder().id(2L).name("Broken").status(DeviceStatus.ONLINE).build();
        when(deviceRepository.findAll()).thenReturn(List.of(broken, device));
        when(metricRepository.findTrend(eq(2L), any(), any(), any(), any())).thenThrow(new IllegalStateException("db"));
        stubTrend(1.0, 70.0, 0.0, 40.0);

        trendService.checkTrends();

        verify(alertService).createAlert(eq(device), eq(AlertType.DISK_TREND), eq(AlertSeverity.WARNING), anyString());
    }

    @Test
    void forecastOfUnknownDeviceThrowsNotFound() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> trendService.getForecast(99L));
    }
}
