package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.DiskInfoDTO;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceDetails;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.DiskInfo;
import com.realtime_monitoring_dashboard.backend.repository.DeviceDetailsRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceDetailsServiceTest {

    private static final Instant BOOT_TIME = Instant.parse("2026-12-01T08:00:00Z");

    @Mock
    private DeviceRepository deviceRepository;
    @Mock
    private DeviceDetailsRepository deviceDetailsRepository;

    @InjectMocks
    private DeviceDetailsService deviceDetailsService;

    private static Device device(Long id) {
        return Device.builder().id(id).name("lab-pc").type("Windows").location("Unknown")
                .status(DeviceStatus.ONLINE).simulated(false).build();
    }

    private static DeviceDetailsRequestDTO request(Long deviceId, List<DiskInfoDTO> disks) {
        return DeviceDetailsRequestDTO.builder()
                .deviceId(deviceId)
                .osName("Windows")
                .osRelease("11")
                .osVersion("10.0.26200")
                .architecture("AMD64")
                .cpuLogicalCores(16)
                .cpuPhysicalCores(8)
                .ramTotalBytes(17_179_869_184L)
                .disks(disks)
                .bootTime(BOOT_TIME)
                .ipAddress("192.168.1.20")
                .agentVersion("1.1.0")
                .pythonVersion("3.13.1")
                .build();
    }

    private DeviceDetails captureSaved() {
        ArgumentCaptor<DeviceDetails> captor = ArgumentCaptor.forClass(DeviceDetails.class);
        verify(deviceDetailsRepository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void firstReportCreatesDetailsForTheDevice() {
        Device device = device(5L);
        when(deviceRepository.findById(5L)).thenReturn(Optional.of(device));
        when(deviceDetailsRepository.findByDeviceId(5L)).thenReturn(Optional.empty());

        deviceDetailsService.saveDetails(request(5L, List.of(new DiskInfoDTO("C:\\", 512_000_000_000L))));

        DeviceDetails saved = captureSaved();
        assertThat(saved.getDevice()).isSameAs(device);
        assertThat(saved.getOsName()).isEqualTo("Windows");
        assertThat(saved.getCpuLogicalCores()).isEqualTo(16);
        assertThat(saved.getCpuPhysicalCores()).isEqualTo(8);
        assertThat(saved.getRamTotalBytes()).isEqualTo(17_179_869_184L);
        assertThat(saved.getDisks()).containsExactly(new DiskInfo("C:\\", 512_000_000_000L));
        assertThat(saved.getBootTime()).isEqualTo(LocalDateTime.ofInstant(BOOT_TIME, ZoneId.systemDefault()));
        assertThat(saved.getIpAddress()).isEqualTo("192.168.1.20");
        assertThat(saved.getUpdatedAt()).isNotNull();
    }

    @Test
    void nextReportOverwritesTheSameRowAndReplacesDisks() {
        Device device = device(5L);
        DeviceDetails existing = DeviceDetails.builder()
                .id(9L).device(device).osName("Windows").cpuLogicalCores(4).ramTotalBytes(1L)
                .disks(new ArrayList<>(List.of(new DiskInfo("C:\\", 1L), new DiskInfo("D:\\", 2L))))
                .bootTime(LocalDateTime.of(2026, 1, 1, 0, 0)).updatedAt(LocalDateTime.of(2026, 1, 1, 0, 0))
                .build();
        when(deviceRepository.findById(5L)).thenReturn(Optional.of(device));
        when(deviceDetailsRepository.findByDeviceId(5L)).thenReturn(Optional.of(existing));

        deviceDetailsService.saveDetails(request(5L, List.of(new DiskInfoDTO("C:\\", 3L))));

        DeviceDetails saved = captureSaved();
        assertThat(saved).isSameAs(existing);
        assertThat(saved.getId()).isEqualTo(9L);
        assertThat(saved.getCpuLogicalCores()).isEqualTo(16);
        assertThat(saved.getDisks()).containsExactly(new DiskInfo("C:\\", 3L));
        assertThat(saved.getUpdatedAt()).isAfter(LocalDateTime.of(2026, 1, 1, 0, 0));
    }

    @Test
    void optionalValuesMayBeMissing() {
        when(deviceRepository.findById(5L)).thenReturn(Optional.of(device(5L)));
        when(deviceDetailsRepository.findByDeviceId(5L)).thenReturn(Optional.empty());
        DeviceDetailsRequestDTO request = request(5L, List.of());
        request.setCpuPhysicalCores(null);
        request.setIpAddress(null);
        request.setOsRelease(null);

        deviceDetailsService.saveDetails(request);

        DeviceDetails saved = captureSaved();
        assertThat(saved.getCpuPhysicalCores()).isNull();
        assertThat(saved.getIpAddress()).isNull();
        assertThat(saved.getDisks()).isEmpty();
    }

    @Test
    void reportForUnknownDeviceThrowsAndSavesNothing() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> deviceDetailsService.saveDetails(request(99L, List.of())))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Device with ID 99 does not exist");
        verify(deviceDetailsRepository, never()).save(any());
    }

    @Test
    void getDetailsMapsEntityToDto() {
        DeviceDetails details = DeviceDetails.builder()
                .id(9L).device(device(5L)).osName("Linux").osRelease("6.8.0").architecture("x86_64")
                .cpuLogicalCores(4).ramTotalBytes(8L)
                .disks(new ArrayList<>(List.of(new DiskInfo("/", 100L), new DiskInfo("/home", 200L))))
                .bootTime(LocalDateTime.ofInstant(BOOT_TIME, ZoneId.systemDefault()))
                .updatedAt(LocalDateTime.ofInstant(BOOT_TIME.plusSeconds(60), ZoneId.systemDefault()))
                .build();
        when(deviceRepository.existsById(5L)).thenReturn(true);
        when(deviceDetailsRepository.findByDeviceId(5L)).thenReturn(Optional.of(details));

        DeviceDetailsDTO dto = deviceDetailsService.getDetails(5L);

        assertThat(dto.getDeviceId()).isEqualTo(5L);
        assertThat(dto.getOsName()).isEqualTo("Linux");
        assertThat(dto.getDisks()).containsExactly(new DiskInfoDTO("/", 100L), new DiskInfoDTO("/home", 200L));
        assertThat(dto.getBootTime()).isEqualTo(BOOT_TIME);
        assertThat(dto.getUpdatedAt()).isEqualTo(BOOT_TIME.plusSeconds(60));
    }

    @Test
    void getDetailsOfUnknownDeviceThrows() {
        when(deviceRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> deviceDetailsService.getDetails(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Device with ID 99 does not exist");
    }

    @Test
    void getDetailsOfDeviceThatNeverReportedThrowsWithOwnMessage() {
        when(deviceRepository.existsById(5L)).thenReturn(true);
        when(deviceDetailsRepository.findByDeviceId(5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> deviceDetailsService.getDetails(5L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Device with ID 5 has not reported its details yet");
    }
}
