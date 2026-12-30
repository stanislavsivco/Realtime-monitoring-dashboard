package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.TransactionStatus;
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

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MetricServiceTest {

    @Mock
    private MetricRepository metricRepository;
    @Mock
    private DeviceRepository deviceRepository;
    @Mock
    private AlertService alertService;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private DeviceStatusCalculator statusCalculator;
    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private MetricService metricService;

    @BeforeEach
    void deviceExists() {
        when(deviceRepository.existsById(any(Long.class))).thenReturn(true);
    }

    @BeforeEach
    void transactionTemplateRunsTheCallback() {
        doAnswer(inv -> {
            Consumer<TransactionStatus> callback = inv.getArgument(0);
            callback.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }

    private void stubLockedDevices(Device... devices) {
        for (Device device : devices) {
            when(deviceRepository.findByIdForUpdate(device.getId())).thenReturn(Optional.of(device));
        }
    }

    private static Device device(Long id, String name, DeviceStatus status) {
        return Device.builder().id(id).name(name).type("Server").location("DC1").status(status).build();
    }

    private static Metric metric(Long id, Device device) {
        return Metric.builder().id(id).device(device).timestamp(LocalDateTime.now())
                .cpu(45.5).ram(60.0).disk(30.0).latencyMs(20)
                .networkInMbps(100.0).networkOutMbps(50.0).build();
    }

    private void stubSavesToEchoArguments() {
        when(metricRepository.save(any(Metric.class))).thenAnswer(inv -> inv.getArgument(0));
        when(deviceRepository.save(any(Device.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void saveMetricStoresAllFieldsIncludingNetworkThroughput() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        IngestMetricRequestDTO input = IngestMetricRequestDTO.builder().deviceId(1L)
                .cpu(45.5).ram(60.0).disk(30.0).latencyMs(20)
                .networkInMbps(123.4).networkOutMbps(56.7).build();

        MetricDTO result = metricService.saveMetric(input);

        ArgumentCaptor<Metric> captor = ArgumentCaptor.forClass(Metric.class);
        verify(metricRepository).save(captor.capture());
        Metric saved = captor.getValue();
        assertThat(saved.getDevice()).isSameAs(device);
        assertThat(saved.getCpu()).isEqualTo(45.5);
        assertThat(saved.getNetworkInMbps()).isEqualTo(123.4);
        assertThat(saved.getNetworkOutMbps()).isEqualTo(56.7);

        assertThat(result.getDeviceId()).isEqualTo(1L);
        assertThat(result.getNetworkInMbps()).isEqualTo(123.4);
        verify(messagingTemplate).convertAndSend(eq("/topic/metrics"), any(MetricDTO.class));
    }

    @Test
    void saveMetricAlwaysUsesServerTime() {
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device(1L, "Server-1", DeviceStatus.ONLINE)));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();
        LocalDateTime before = LocalDateTime.now();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(10.0).ram(10.0).disk(10.0).build());

        ArgumentCaptor<Metric> captor = ArgumentCaptor.forClass(Metric.class);
        verify(metricRepository).save(captor.capture());
        assertThat(captor.getValue().getTimestamp()).isBetween(before, LocalDateTime.now());
    }

    @Test
    void saveMetricThrowsNotFoundWhenDeviceMissing() {
        when(deviceRepository.findByIdForUpdate(99L)).thenReturn(Optional.empty());

        IngestMetricRequestDTO input = IngestMetricRequestDTO.builder().deviceId(99L).cpu(10.0).ram(10.0).disk(10.0).build();
        ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class,
                () -> metricService.saveMetric(input));

        assertThat(ex.getMessage()).contains("99");
        verify(metricRepository, never()).save(any(Metric.class));
    }

    @Test
    void transitionToCriticalResolvesOldAlertsAndCreatesCriticalAlert() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.CRITICAL);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(95.0).ram(50.0).disk(50.0).build());

        verify(alertService).resolveActiveAlertsForDevice(same(device));
        verify(alertService).createAlert(same(device), eq(AlertType.LOAD), eq(AlertSeverity.CRITICAL), contains("Server-1"));
        assertThat(device.getStatus()).isEqualTo(DeviceStatus.CRITICAL);
    }

    @Test
    void transitionToWarningResolvesOldAlertsAndCreatesWarningAlert() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.WARNING);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(80.0).ram(50.0).disk(50.0).build());

        verify(alertService).resolveActiveAlertsForDevice(same(device));
        verify(alertService).createAlert(same(device), eq(AlertType.LOAD), eq(AlertSeverity.WARNING), anyString());
        assertThat(device.getStatus()).isEqualTo(DeviceStatus.WARNING);
    }

    @Test
    void transitionToOnlineOnlyResolvesWithoutCreatingAlert() {
        Device device = device(1L, "Server-1", DeviceStatus.CRITICAL);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(10.0).ram(10.0).disk(10.0).build());

        verify(alertService).resolveActiveAlertsForDevice(same(device));
        verify(alertService, never()).createAlert(any(Device.class), any(AlertType.class), any(AlertSeverity.class), anyString());
        assertThat(device.getStatus()).isEqualTo(DeviceStatus.ONLINE);
    }

    @Test
    void unchangedStatusDoesNotTriggerResolve() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(10.0).ram(10.0).disk(10.0).build());

        verify(alertService, never()).resolveActiveAlertsForDevice(any(Device.class));
        verify(alertService, never()).createAlert(any(Device.class), any(AlertType.class), any(AlertSeverity.class), anyString());
    }

    @Test
    void repeatedCriticalReadingsKeepCreatingAlertsWithoutResolving() {
        Device device = device(1L, "Server-1", DeviceStatus.CRITICAL);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.CRITICAL);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(95.0).ram(50.0).disk(50.0).build());

        verify(alertService, never()).resolveActiveAlertsForDevice(any(Device.class));
        verify(alertService).createAlert(same(device), eq(AlertType.LOAD), eq(AlertSeverity.CRITICAL), anyString());
    }

    @Test
    void checkOfflineDevicesMarksDeviceOfflineWhenNoMetricsExist() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(device));
        stubLockedDevices(device);
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(Optional.empty());
        stubSavesToEchoArguments();

        metricService.checkOfflineDevices();

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.OFFLINE);
        verify(deviceRepository).save(device);
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
        verify(alertService, never()).createAlert(any(Device.class), any(AlertType.class), any(AlertSeverity.class), any(String.class));
    }

    @Test
    void checkOfflineDevicesMarksDeviceOfflineWhenLatestMetricIsStale() {
        Device device = device(1L, "Server-1", DeviceStatus.WARNING);
        when(deviceRepository.findAll()).thenReturn(List.of(device));
        stubLockedDevices(device);
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(
                Optional.of(Metric.builder().timestamp(LocalDateTime.now().minusSeconds(120)).build()));
        stubSavesToEchoArguments();

        metricService.checkOfflineDevices();

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.OFFLINE);
        verify(deviceRepository).save(device);
        verify(alertService).resolveActiveAlertsForDevice(device);
        verify(alertService).createAlert(eq(device), eq(AlertType.OFFLINE), eq(AlertSeverity.CRITICAL), contains("Server-1 is offline"));
    }

    @Test
    void checkOfflineDevicesContinuesWhenOneDeviceFails() {
        Device failing = device(1L, "Server-1", DeviceStatus.ONLINE);
        Device stale = device(2L, "Server-2", DeviceStatus.ONLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(failing, stale));
        stubLockedDevices(failing, stale);
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenThrow(new IllegalStateException("database error"));
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(2L)).thenReturn(Optional.empty());
        stubSavesToEchoArguments();

        metricService.checkOfflineDevices();

        assertThat(failing.getStatus()).isEqualTo(DeviceStatus.ONLINE);
        assertThat(stale.getStatus()).isEqualTo(DeviceStatus.OFFLINE);
    }

    @Test
    void checkOfflineDevicesWaitsAfterStartupForAgentsToReportAgain() throws NoSuchMethodException {
        Scheduled scheduled = MetricService.class.getMethod("checkOfflineDevices").getAnnotation(Scheduled.class);

        assertThat(scheduled.initialDelay()).isGreaterThanOrEqualTo(30_000L);
    }

    @Test
    void checkOfflineDevicesLeavesFreshDeviceUntouched() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(device));
        stubLockedDevices(device);
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(
                Optional.of(Metric.builder().timestamp(LocalDateTime.now()).build()));

        metricService.checkOfflineDevices();

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.ONLINE);
        verify(deviceRepository, never()).save(any(Device.class));
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
        verify(alertService, never()).createAlert(any(Device.class), any(AlertType.class), any(AlertSeverity.class), any(String.class));
    }

    @Test
    void checkOfflineDevicesSkipsDevicesAlreadyOffline() {
        Device device = device(1L, "Server-1", DeviceStatus.OFFLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(device));

        metricService.checkOfflineDevices();

        verify(metricRepository, never()).findTopByDeviceIdOrderByTimestampDesc(any(Long.class));
        verify(deviceRepository, never()).save(any(Device.class));
        verify(alertService, never()).createAlert(any(Device.class), any(AlertType.class), any(AlertSeverity.class), any(String.class));
    }

    @Test
    void checkOfflineDevicesChecksEveryDeviceInItsOwnTransaction() {
        Device first = device(1L, "Server-1", DeviceStatus.ONLINE);
        Device second = device(2L, "Server-2", DeviceStatus.ONLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(first, second));
        stubLockedDevices(first, second);
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(any(Long.class))).thenReturn(
                Optional.of(Metric.builder().timestamp(LocalDateTime.now()).build()));

        metricService.checkOfflineDevices();

        verify(transactionTemplate, times(2)).executeWithoutResult(any());
        verify(deviceRepository).findByIdForUpdate(1L);
        verify(deviceRepository).findByIdForUpdate(2L);
    }

    @Test
    void checkOfflineDevicesTrustsTheLockedRowOverTheFirstRead() {
        Device listed = device(1L, "Server-1", DeviceStatus.ONLINE);
        Device lockedMeanwhileOffline = device(1L, "Server-1", DeviceStatus.OFFLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(listed));
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(lockedMeanwhileOffline));

        metricService.checkOfflineDevices();

        verify(metricRepository, never()).findTopByDeviceIdOrderByTimestampDesc(any(Long.class));
        verify(deviceRepository, never()).save(any(Device.class));
        verify(alertService, never()).createAlert(any(Device.class), any(AlertType.class), any(AlertSeverity.class), any(String.class));
    }

    @Test
    void checkOfflineDevicesSkipsDeviceDeletedSinceTheListWasRead() {
        Device listed = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findAll()).thenReturn(List.of(listed));
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        metricService.checkOfflineDevices();

        verify(metricRepository, never()).findTopByDeviceIdOrderByTimestampDesc(any(Long.class));
        verify(deviceRepository, never()).save(any(Device.class));
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void getLatestMetricReturnsMappedDto() {
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L))
                .thenReturn(Optional.of(metric(5L, device(1L, "Server-1", DeviceStatus.ONLINE))));

        MetricDTO dto = metricService.getLatestMetricByDeviceId(1L);

        assertThat(dto.getId()).isEqualTo(5L);
        assertThat(dto.getCpu()).isEqualTo(45.5);
        assertThat(dto.getNetworkOutMbps()).isEqualTo(50.0);
    }

    @Test
    void getLatestMetricThrowsWhenNoneExist() {
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> metricService.getLatestMetricByDeviceId(99L));
    }

    @Test
    void pagedMetricsUseDateFilterWhenBothDatesGiven() {
        Pageable pageable = PageRequest.of(0, 20);
        LocalDateTime start = LocalDateTime.of(2026, 9, 1, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 9, 30, 23, 59);
        Page<Metric> page = new PageImpl<>(List.of(metric(1L, device(1L, "Server-1", DeviceStatus.ONLINE))), pageable, 1);
        when(metricRepository.findByDeviceIdAndTimestampBetween(1L, start, end, pageable)).thenReturn(page);

        Page<MetricDTO> result = metricService.getMetricsByDeviceIdPaged(1L, start, end, pageable);

        assertThat(result.getContent()).hasSize(1);
        verify(metricRepository, never()).findByDeviceId(any(Long.class), any(Pageable.class));
    }

    @Test
    void pagedMetricsIgnoreFilterWhenDatesMissing() {
        Pageable pageable = PageRequest.of(0, 20);
        when(metricRepository.findByDeviceId(1L, pageable)).thenReturn(new PageImpl<>(List.of()));

        metricService.getMetricsByDeviceIdPaged(1L, null, null, pageable);

        verify(metricRepository, never()).findByDeviceIdAndTimestampBetween(
                any(Long.class), any(LocalDateTime.class), any(LocalDateTime.class), any(Pageable.class));
    }

    @Test
    void pagedMetricsFilterFromStartDateWhenOnlyStartGiven() {
        Pageable pageable = PageRequest.of(0, 20);
        LocalDateTime start = LocalDateTime.of(2026, 9, 1, 0, 0);
        when(metricRepository.findByDeviceIdAndTimestampGreaterThanEqual(1L, start, pageable)).thenReturn(new PageImpl<>(List.of()));

        metricService.getMetricsByDeviceIdPaged(1L, start, null, pageable);

        verify(metricRepository).findByDeviceIdAndTimestampGreaterThanEqual(1L, start, pageable);
        verify(metricRepository, never()).findByDeviceId(any(Long.class), any(Pageable.class));
    }

    @Test
    void pagedMetricsFilterUntilEndDateWhenOnlyEndGiven() {
        Pageable pageable = PageRequest.of(0, 20);
        LocalDateTime end = LocalDateTime.of(2026, 9, 30, 0, 0);
        when(metricRepository.findByDeviceIdAndTimestampLessThanEqual(1L, end, pageable)).thenReturn(new PageImpl<>(List.of()));

        metricService.getMetricsByDeviceIdPaged(1L, null, end, pageable);

        verify(metricRepository).findByDeviceIdAndTimestampLessThanEqual(1L, end, pageable);
        verify(metricRepository, never()).findByDeviceId(any(Long.class), any(Pageable.class));
    }

    @Test
    void pagedMetricsThrowWhenDeviceDoesNotExist() {
        when(deviceRepository.existsById(99L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class,
                () -> metricService.getMetricsByDeviceIdPaged(99L, null, null, PageRequest.of(0, 20)));

        verify(metricRepository, never()).findByDeviceId(any(Long.class), any(Pageable.class));
    }

    @Test
    void summaryThrowsWhenDeviceDoesNotExist() {
        when(deviceRepository.existsById(99L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class, () -> metricService.getMetricSummary(99L, null, null));

        verify(metricRepository, never()).getMetricSummary(any(Long.class), any(LocalDateTime.class), any(LocalDateTime.class));
    }

    @Test
    void summaryDefaultsToLastSevenDays() {
        MetricSummaryDTO summary = MetricSummaryDTO.builder().avgCpu(42.0).build();
        when(metricRepository.getMetricSummary(eq(1L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(summary);
        LocalDateTime before = LocalDateTime.now();

        MetricSummaryDTO result = metricService.getMetricSummary(1L, null, null);

        LocalDateTime after = LocalDateTime.now();
        assertThat(result).isSameAs(summary);
        ArgumentCaptor<LocalDateTime> start = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> end = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(metricRepository).getMetricSummary(eq(1L), start.capture(), end.capture());
        assertThat(start.getValue()).isBetween(before.minusDays(7), after.minusDays(7));
        assertThat(end.getValue()).isBetween(before, after);
    }

    @Test
    void summaryPassesExplicitDatesThrough() {
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 1, 2, 0, 0);

        metricService.getMetricSummary(1L, start, end);

        verify(metricRepository).getMetricSummary(1L, start, end);
    }

    @Test
    void statusChangeIsBroadcastToDevicesTopic() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.WARNING);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(80.0).ram(50.0).disk(50.0).build());

        ArgumentCaptor<DeviceDTO> captor = ArgumentCaptor.forClass(DeviceDTO.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(1L);
        assertThat(captor.getValue().getStatus()).isEqualTo(DeviceStatus.WARNING);
    }

    @Test
    void offlineDeviceComingBackIsBroadcastAsOnline() {
        Device device = device(1L, "Server-1", DeviceStatus.OFFLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(10.0).ram(10.0).disk(10.0).build());

        ArgumentCaptor<DeviceDTO> captor = ArgumentCaptor.forClass(DeviceDTO.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(DeviceStatus.ONLINE);
    }

    @Test
    void unchangedStatusIsNotBroadcastToDevicesTopic() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        metricService.saveMetric(IngestMetricRequestDTO.builder().deviceId(1L).cpu(10.0).ram(10.0).disk(10.0).build());

        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void pagedMetricsRejectStartAfterEnd() {
        LocalDateTime start = LocalDateTime.of(2026, 9, 30, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 9, 1, 0, 0);

        assertThrows(IllegalArgumentException.class,
                () -> metricService.getMetricsByDeviceIdPaged(1L, start, end, PageRequest.of(0, 20)));

        verify(metricRepository, never()).findByDeviceIdAndTimestampBetween(
                any(Long.class), any(LocalDateTime.class), any(LocalDateTime.class), any(Pageable.class));
    }

    @Test
    void summaryRejectsStartAfterEnd() {
        LocalDateTime start = LocalDateTime.of(2026, 9, 30, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 9, 1, 0, 0);

        assertThrows(IllegalArgumentException.class, () -> metricService.getMetricSummary(1L, start, end));

        verify(metricRepository, never()).getMetricSummary(any(Long.class), any(LocalDateTime.class), any(LocalDateTime.class));
    }

    @Test
    void summaryWithOnlyEndDateUsesSevenDaysBeforeIt() {
        LocalDateTime end = LocalDateTime.of(2026, 9, 30, 0, 0);

        metricService.getMetricSummary(1L, null, end);

        verify(metricRepository).getMetricSummary(1L, end.minusDays(7), end);
    }

    @Test
    void thresholdChangeTurnsDeviceCriticalRightAwayAndBroadcastsIt() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(Optional.of(metric(5L, device)));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.CRITICAL);
        stubSavesToEchoArguments();

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.CRITICAL);
        verify(alertService).resolveActiveAlertsForDevice(device);
        verify(alertService).createAlert(same(device), eq(AlertType.LOAD), eq(AlertSeverity.CRITICAL), anyString());
        ArgumentCaptor<DeviceDTO> captor = ArgumentCaptor.forClass(DeviceDTO.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(DeviceStatus.CRITICAL);
    }

    @Test
    void thresholdChangeBackToNormalTurnsDeviceOnlineAndResolvesAlerts() {
        Device device = device(1L, "Server-1", DeviceStatus.WARNING);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(Optional.of(metric(5L, device)));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.ONLINE);
        verify(alertService).resolveActiveAlertsForDevice(device);
        verify(alertService, never()).createAlert(any(), any(), any(), anyString());
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void thresholdChangeWithoutStatusChangeDoesNotBroadcastOrStoreMetric() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(Optional.of(metric(5L, device)));
        when(statusCalculator.calculate(any(Device.class), any(Metric.class))).thenReturn(DeviceStatus.ONLINE);
        stubSavesToEchoArguments();

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        verify(alertService, never()).resolveActiveAlertsForDevice(any());
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
        verify(metricRepository, never()).save(any(Metric.class));
    }

    @Test
    void thresholdChangeKeepsOfflineDeviceOffline() {
        Device device = device(1L, "Server-1", DeviceStatus.OFFLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        assertThat(device.getStatus()).isEqualTo(DeviceStatus.OFFLINE);
        verify(statusCalculator, never()).calculate(any(), any());
        verify(deviceRepository, never()).save(any(Device.class));
    }

    @Test
    void thresholdChangeIgnoresDeviceWithoutMetrics() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(Optional.empty());

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        verify(statusCalculator, never()).calculate(any(), any());
        verify(deviceRepository, never()).save(any(Device.class));
    }

    @Test
    void thresholdChangeIgnoresMetricOlderThanOfflineLimit() {
        Device device = device(1L, "Server-1", DeviceStatus.ONLINE);
        Metric stale = metric(5L, device);
        stale.setTimestamp(LocalDateTime.now().minusMinutes(5));
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(device));
        when(metricRepository.findTopByDeviceIdOrderByTimestampDesc(1L)).thenReturn(Optional.of(stale));

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        verify(statusCalculator, never()).calculate(any(), any());
        verify(deviceRepository, never()).save(any(Device.class));
    }

    @Test
    void thresholdChangeForDeletedDeviceDoesNothing() {
        when(deviceRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        metricService.onThresholdUpdated(new ThresholdUpdatedEvent(1L));

        verify(metricRepository, never()).findTopByDeviceIdOrderByTimestampDesc(any());
        verify(deviceRepository, never()).save(any(Device.class));
    }

    @Test
    void aggregatedMetricsThrowWhenDeviceDoesNotExist() {
        when(deviceRepository.existsById(99L)).thenReturn(false);

        assertThrows(ResourceNotFoundException.class, () -> metricService.getAggregatedMetrics(99L, MetricRange.SIX_HOURS));

        verify(metricRepository, never()).findAggregatedMetrics(any(), any(), any(), any());
    }

    @Test
    void aggregatedMetricsAskTheDatabaseForTheRangeWindowAndBucket() {
        when(metricRepository.findAggregatedMetrics(eq(1L), anyString(), any(), any())).thenReturn(List.of());
        LocalDateTime before = LocalDateTime.now();

        AggregatedMetricsDTO result = metricService.getAggregatedMetrics(1L, MetricRange.ONE_DAY);

        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> to = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(metricRepository).findAggregatedMetrics(eq(1L), eq("300 seconds"), from.capture(), to.capture());
        assertThat(to.getValue()).isAfterOrEqualTo(before).isBeforeOrEqualTo(LocalDateTime.now());
        assertThat(from.getValue()).isEqualTo(to.getValue().minusHours(24));
        assertThat(result.getDeviceId()).isEqualTo(1L);
        assertThat(result.getRange()).isEqualTo("24h");
        assertThat(result.getBucketSeconds()).isEqualTo(300L);
        assertThat(result.getTo()).isEqualTo(to.getValue().atZone(ZoneId.systemDefault()).toInstant());
        assertThat(result.getFrom()).isEqualTo(from.getValue().atZone(ZoneId.systemDefault()).toInstant());
        assertThat(result.getBuckets()).isEmpty();
    }

    @Test
    void aggregatedMetricsRoundValuesAndKeepMissingOnesEmpty() {
        LocalDateTime start = LocalDateTime.of(2026, 10, 21, 12, 0);
        MetricBucketView view = mock(MetricBucketView.class);
        when(view.getBucketStart()).thenReturn(start);
        when(view.getSamples()).thenReturn(3L);
        when(view.getAvgCpu()).thenReturn(33.333333);
        when(view.getMaxCpu()).thenReturn(80.0);
        when(view.getAvgLatencyMs()).thenReturn(20.666666);
        when(view.getAvgNetworkInMbps()).thenReturn(null);
        when(metricRepository.findAggregatedMetrics(eq(1L), anyString(), any(), any())).thenReturn(List.of(view));

        MetricBucketDTO bucket = metricService.getAggregatedMetrics(1L, MetricRange.SIX_HOURS).getBuckets().get(0);

        assertThat(bucket.getTimestamp()).isEqualTo(start.atZone(ZoneId.systemDefault()).toInstant());
        assertThat(bucket.getSamples()).isEqualTo(3L);
        assertThat(bucket.getAvgCpu()).isEqualTo(33.33);
        assertThat(bucket.getMaxCpu()).isEqualTo(80.0);
        assertThat(bucket.getAvgLatencyMs()).isEqualTo(20.67);
        assertThat(bucket.getAvgNetworkInMbps()).isNull();
    }
}
