package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.DiskInfoDTO;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceDetails;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.repository.DeviceDetailsRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.security.DeviceTokenService;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DeviceDetailsService.class, DeviceService.class, DeviceTokenService.class})
class DeviceDetailsIntegrationTest {

    private static final Instant BOOT_TIME = Instant.parse("2026-12-01T08:00:00Z");

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private DeviceDetailsService deviceDetailsService;
    @Autowired
    private DeviceService deviceService;
    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private DeviceDetailsRepository deviceDetailsRepository;
    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private SimpMessagingTemplate messagingTemplate;

    private Device device(String name) {
        return deviceRepository.save(Device.builder()
                .name(name).type("Linux").location("Unknown").status(DeviceStatus.ONLINE).simulated(false).build());
    }

    private static DeviceDetailsRequestDTO request(Long deviceId, int cores, List<DiskInfoDTO> disks) {
        return DeviceDetailsRequestDTO.builder()
                .deviceId(deviceId)
                .osName("Linux")
                .osRelease("6.8.0")
                .architecture("x86_64")
                .cpuLogicalCores(cores)
                .ramTotalBytes(8_589_934_592L)
                .disks(disks)
                .bootTime(BOOT_TIME)
                .ipAddress("10.0.0.5")
                .agentVersion("1.1.0")
                .build();
    }

    private void saveAndClear(DeviceDetailsRequestDTO request) {
        deviceDetailsService.saveDetails(request);
        entityManager.flush();
        entityManager.clear();
    }

    private int diskRows() {
        return jdbcTemplate.queryForObject("select count(*) from device_detail_disks", Integer.class);
    }

    @Test
    void savedDetailsAreReadBackWithDisksInOrder() {
        Long id = device("details-read").getId();

        saveAndClear(request(id, 4, List.of(new DiskInfoDTO("/", 100L), new DiskInfoDTO("/home", 200L))));

        DeviceDetailsDTO dto = deviceDetailsService.getDetails(id);
        assertThat(dto.getDeviceId()).isEqualTo(id);
        assertThat(dto.getOsName()).isEqualTo("Linux");
        assertThat(dto.getCpuLogicalCores()).isEqualTo(4);
        assertThat(dto.getCpuPhysicalCores()).isNull();
        assertThat(dto.getDisks()).containsExactly(new DiskInfoDTO("/", 100L), new DiskInfoDTO("/home", 200L));
        assertThat(dto.getBootTime()).isEqualTo(BOOT_TIME);
        assertThat(dto.getUpdatedAt()).isNotNull();
    }

    @Test
    void secondReportUpdatesTheSameRowAndRemovesOldDisks() {
        Long id = device("details-update").getId();
        saveAndClear(request(id, 4, List.of(new DiskInfoDTO("/", 100L), new DiskInfoDTO("/data", 300L))));

        saveAndClear(request(id, 8, List.of(new DiskInfoDTO("/", 150L))));

        assertThat(deviceDetailsRepository.count()).isEqualTo(1);
        assertThat(diskRows()).isEqualTo(1);
        DeviceDetailsDTO dto = deviceDetailsService.getDetails(id);
        assertThat(dto.getCpuLogicalCores()).isEqualTo(8);
        assertThat(dto.getDisks()).containsExactly(new DiskInfoDTO("/", 150L));
    }

    @Test
    void databaseRejectsSecondDetailsRowForTheSameDevice() {
        Device device = device("details-unique");
        saveAndClear(request(device.getId(), 4, List.of()));
        Device managed = entityManager.find(Device.class, device.getId());

        assertThrows(DataIntegrityViolationException.class, () -> deviceDetailsRepository.saveAndFlush(
                DeviceDetails.builder().device(managed).osName("Linux").cpuLogicalCores(1).ramTotalBytes(1L)
                        .bootTime(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build()));
    }

    @Test
    void deleteDeviceRemovesItsDetailsAndDisks() {
        Long id = device("details-delete").getId();
        saveAndClear(request(id, 4, List.of(new DiskInfoDTO("/", 100L), new DiskInfoDTO("/home", 200L))));

        deviceService.deleteDevice(id);
        entityManager.flush();

        assertThat(deviceRepository.existsById(id)).isFalse();
        assertThat(deviceDetailsRepository.findByDeviceId(id)).isEmpty();
        assertThat(diskRows()).isZero();
    }

    @Test
    void deleteDeviceKeepsDetailsOfOtherDevices() {
        Long toDelete = device("details-delete-me").getId();
        Long toKeep = device("details-keep-me").getId();
        saveAndClear(request(toDelete, 4, List.of(new DiskInfoDTO("/", 100L))));
        saveAndClear(request(toKeep, 2, List.of(new DiskInfoDTO("C:\\", 200L))));

        deviceService.deleteDevice(toDelete);
        entityManager.flush();

        assertThat(deviceDetailsService.getDetails(toKeep).getDisks()).containsExactly(new DiskInfoDTO("C:\\", 200L));
        assertThat(diskRows()).isEqualTo(1);
    }
}
