package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.realtime_monitoring_dashboard.backend.dto.AgentRegistrationDTO;
import com.realtime_monitoring_dashboard.backend.dto.BlockedDeviceDTO;
import com.realtime_monitoring_dashboard.backend.dto.CreateDeviceRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDTO;
import com.realtime_monitoring_dashboard.backend.dto.RegisterAgentRequestDTO;
import com.realtime_monitoring_dashboard.backend.exception.DeviceAlreadyEnrolledException;
import com.realtime_monitoring_dashboard.backend.exception.DeviceBlockedException;
import com.realtime_monitoring_dashboard.backend.exception.DeviceNameAlreadyExistsException;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.BlockedDevice;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceDetails;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.repository.AlertRepository;
import com.realtime_monitoring_dashboard.backend.repository.BlockedDeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceDetailsRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;
import com.realtime_monitoring_dashboard.backend.repository.ThresholdRepository;
import com.realtime_monitoring_dashboard.backend.security.DeviceTokenService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceServiceTest {

    private static final String MACHINE_ID = "0123456789abcdef".repeat(4);
    private static final String OTHER_MACHINE_ID = "fedcba9876543210".repeat(4);

    @Mock
    private DeviceRepository deviceRepository;
    @Mock
    private MetricRepository metricRepository;
    @Mock
    private AlertRepository alertRepository;
    @Mock
    private ThresholdRepository thresholdRepository;
    @Mock
    private BlockedDeviceRepository blockedDeviceRepository;
    @Mock
    private DeviceDetailsRepository deviceDetailsRepository;
    @Mock
    private DeviceTokenService deviceTokenService;
    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @InjectMocks
    private DeviceService deviceService;

    private static Device device(Long id, String name, DeviceStatus status) {
        return Device.builder().id(id).name(name).type("Server").location("DC1").status(status).build();
    }

    private static Device agentDevice(Long id, String name, String machineIdHash) {
        Device device = device(id, name, DeviceStatus.ONLINE);
        device.setMachineIdHash(machineIdHash);
        return device;
    }

    @Test
    void getAllDevicesSortsByStatusPriority() {
        when(deviceRepository.findAll()).thenReturn(List.of(
                device(1L, "online-dev", DeviceStatus.ONLINE),
                device(2L, "warning-dev", DeviceStatus.WARNING),
                device(3L, "critical-dev", DeviceStatus.CRITICAL),
                device(4L, "offline-dev", DeviceStatus.OFFLINE)));

        List<DeviceDTO> result = deviceService.getAllDevices();

        assertThat(result).extracting(DeviceDTO::getName)
                .containsExactly("critical-dev", "offline-dev", "warning-dev", "online-dev");
    }

    @Test
    void getAllDevicesReturnsEmptyListWhenNoDevices() {
        when(deviceRepository.findAll()).thenReturn(List.of());

        assertThat(deviceService.getAllDevices()).isEmpty();
    }

    @Test
    void getAllDevicesReflectsPersistedStatusDirectly() {
        when(deviceRepository.findAll()).thenReturn(List.of(device(1L, "d", DeviceStatus.WARNING)));

        assertThat(deviceService.getAllDevices().get(0).getStatus()).isEqualTo(DeviceStatus.WARNING);
    }

    @Test
    void getDeviceByIdReturnsMappedDto() {
        when(deviceRepository.findById(1L)).thenReturn(Optional.of(device(1L, "Server-1", DeviceStatus.ONLINE)));

        DeviceDTO dto = deviceService.getDeviceById(1L);

        assertThat(dto.getId()).isEqualTo(1L);
        assertThat(dto.getName()).isEqualTo("Server-1");
        assertThat(dto.getType()).isEqualTo("Server");
        assertThat(dto.getLocation()).isEqualTo("DC1");
        assertThat(dto.getStatus()).isEqualTo(DeviceStatus.ONLINE);
    }

    @Test
    void getDeviceByIdThrowsWhenMissing() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class,
                () -> deviceService.getDeviceById(99L));

        assertThat(ex.getMessage()).contains("99");
    }

    @Test
    void createDeviceSavesAndBroadcasts() {
        when(deviceRepository.saveAndFlush(any(Device.class))).thenAnswer(inv -> {
            Device d = inv.getArgument(0);
            d.setId(10L);
            return d;
        });

        DeviceDTO result = deviceService.createDevice(
                new CreateDeviceRequestDTO("Router-1", "Router", "Kosice"));

        ArgumentCaptor<Device> saved = ArgumentCaptor.forClass(Device.class);
        verify(deviceRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Router-1");
        assertThat(saved.getValue().getType()).isEqualTo("Router");
        assertThat(saved.getValue().getLocation()).isEqualTo("Kosice");
        assertThat(saved.getValue().getStatus()).isEqualTo(DeviceStatus.OFFLINE);
        assertThat(saved.getValue().isSimulated()).isFalse();

        assertThat(result.getId()).isEqualTo(10L);
        assertThat(result.isSimulated()).isFalse();
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void createDeviceWithTakenNameThrowsConflictWithoutSaving() {
        when(deviceRepository.existsByName("Router-1")).thenReturn(true);

        DeviceNameAlreadyExistsException ex = assertThrows(DeviceNameAlreadyExistsException.class,
                () -> deviceService.createDevice(
                        new CreateDeviceRequestDTO("Router-1", "Router", "Kosice")));

        assertThat(ex.getMessage()).contains("Router-1");
        verify(deviceRepository, never()).saveAndFlush(any(Device.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void createDeviceMapsConcurrentDuplicateToConflict() {
        when(deviceRepository.existsByName("Router-1")).thenReturn(false);
        when(deviceRepository.saveAndFlush(any(Device.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThrows(DeviceNameAlreadyExistsException.class,
                () -> deviceService.createDevice(
                        new CreateDeviceRequestDTO("Router-1", "Router", "Kosice")));

        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void updateDeviceChangesFieldsAndBroadcasts() {
        Device existing = device(5L, "old-name", DeviceStatus.ONLINE);
        when(deviceRepository.findById(5L)).thenReturn(Optional.of(existing));
        when(deviceRepository.saveAndFlush(any(Device.class))).thenAnswer(inv -> inv.getArgument(0));

        DeviceDTO result = deviceService.updateDevice(5L,
                new CreateDeviceRequestDTO("new-name", "Switch", "Bratislava"));

        assertThat(existing.getName()).isEqualTo("new-name");
        assertThat(existing.getType()).isEqualTo("Switch");
        assertThat(existing.getLocation()).isEqualTo("Bratislava");
        assertThat(existing.getStatus()).isEqualTo(DeviceStatus.ONLINE);
        assertThat(result.getName()).isEqualTo("new-name");
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void updateDeviceKeepingOwnNameIsAllowed() {
        Device existing = device(5L, "same-name", DeviceStatus.ONLINE);
        when(deviceRepository.findById(5L)).thenReturn(Optional.of(existing));
        when(deviceRepository.existsByNameAndIdNot("same-name", 5L)).thenReturn(false);
        when(deviceRepository.saveAndFlush(any(Device.class))).thenAnswer(inv -> inv.getArgument(0));

        DeviceDTO result = deviceService.updateDevice(5L,
                new CreateDeviceRequestDTO("same-name", "Switch", "Bratislava"));

        assertThat(result.getName()).isEqualTo("same-name");
    }

    @Test
    void updateDeviceToNameOfAnotherDeviceThrowsConflict() {
        Device existing = device(5L, "old-name", DeviceStatus.ONLINE);
        when(deviceRepository.findById(5L)).thenReturn(Optional.of(existing));
        when(deviceRepository.existsByNameAndIdNot("taken", 5L)).thenReturn(true);

        assertThrows(DeviceNameAlreadyExistsException.class, () -> deviceService.updateDevice(5L,
                new CreateDeviceRequestDTO("taken", "Switch", "Bratislava")));

        assertThat(existing.getName()).isEqualTo("old-name");
        verify(deviceRepository, never()).saveAndFlush(any(Device.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void updateDeviceThrowsWhenMissing() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> deviceService.updateDevice(99L,
                new CreateDeviceRequestDTO("n", "t", "l")));

        verify(deviceRepository, never()).saveAndFlush(any(Device.class));
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void deleteDeviceRemovesDependentRowsBeforeDeviceAndBroadcasts() {
        Device existing = device(3L, "to-delete", DeviceStatus.ONLINE);
        DeviceDetails details = DeviceDetails.builder().id(7L).device(existing).build();
        when(deviceRepository.findById(3L)).thenReturn(Optional.of(existing));
        when(deviceDetailsRepository.findByDeviceId(3L)).thenReturn(Optional.of(details));

        deviceService.deleteDevice(3L);

        InOrder order = inOrder(metricRepository, alertRepository, thresholdRepository, deviceDetailsRepository,
                deviceRepository, messagingTemplate);
        order.verify(metricRepository).deleteByDeviceId(3L);
        order.verify(alertRepository).deleteByDeviceId(3L);
        order.verify(thresholdRepository).deleteByDeviceId(3L);
        order.verify(deviceDetailsRepository).delete(details);
        order.verify(deviceRepository).delete(existing);
        order.verify(deviceRepository).flush();
        order.verify(messagingTemplate).convertAndSend("/topic/devices/delete", 3L);
    }

    @Test
    void deleteDeviceThrowsWhenMissingAndDoesNotBroadcast() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> deviceService.deleteDevice(99L));

        verify(metricRepository, never()).deleteByDeviceId(anyLong());
        verify(alertRepository, never()).deleteByDeviceId(anyLong());
        verify(thresholdRepository, never()).deleteByDeviceId(anyLong());
        verify(deviceRepository, never()).delete(any(Device.class));
        verifyNoInteractions(messagingTemplate, deviceDetailsRepository);
    }

    @Test
    void deleteDeviceWithoutReportedDetailsStillDeletesDevice() {
        Device existing = device(3L, "no-details", DeviceStatus.OFFLINE);
        when(deviceRepository.findById(3L)).thenReturn(Optional.of(existing));
        when(deviceDetailsRepository.findByDeviceId(3L)).thenReturn(Optional.empty());

        deviceService.deleteDevice(3L);

        verify(deviceDetailsRepository, never()).delete(any(DeviceDetails.class));
        verify(deviceRepository).delete(existing);
    }

    @Test
    void deleteAgentDeviceBlocksItsMachine() {
        Device existing = agentDevice(3L, "lab-pc-1a2b3c4d", MACHINE_ID);
        when(deviceRepository.findById(3L)).thenReturn(Optional.of(existing));
        when(blockedDeviceRepository.existsByMachineIdHash(MACHINE_ID)).thenReturn(false);

        deviceService.deleteDevice(3L);

        ArgumentCaptor<BlockedDevice> captor = ArgumentCaptor.forClass(BlockedDevice.class);
        verify(blockedDeviceRepository).save(captor.capture());
        assertThat(captor.getValue().getMachineIdHash()).isEqualTo(MACHINE_ID);
        assertThat(captor.getValue().getDeviceName()).isEqualTo("lab-pc-1a2b3c4d");
        assertThat(captor.getValue().getBlockedAt()).isNotNull();
        verify(messagingTemplate).convertAndSend("/topic/devices/delete", 3L);
    }

    @Test
    void deleteDeviceWithoutMachineIdDoesNotBlockAnything() {
        when(deviceRepository.findById(3L)).thenReturn(Optional.of(device(3L, "manual-router", DeviceStatus.OFFLINE)));

        deviceService.deleteDevice(3L);

        verify(deviceRepository).delete(any(Device.class));
        verifyNoInteractions(blockedDeviceRepository);
    }

    @Test
    void deleteAgentDeviceThatIsAlreadyBlockedDoesNotAddSecondBlock() {
        when(deviceRepository.findById(3L)).thenReturn(Optional.of(agentDevice(3L, "lab-pc", MACHINE_ID)));
        when(blockedDeviceRepository.existsByMachineIdHash(MACHINE_ID)).thenReturn(true);

        deviceService.deleteDevice(3L);

        verify(deviceRepository).delete(any(Device.class));
        verify(blockedDeviceRepository, never()).save(any(BlockedDevice.class));
    }

    @Test
    void getBlockedDevicesMapsNewestFirstWithoutExposingTheHash() {
        when(blockedDeviceRepository.findAllByOrderByBlockedAtDesc()).thenReturn(List.of(
                BlockedDevice.builder().id(2L).machineIdHash(MACHINE_ID).deviceName("newer")
                        .blockedAt(LocalDateTime.of(2026, 11, 16, 10, 0)).build(),
                BlockedDevice.builder().id(1L).machineIdHash(OTHER_MACHINE_ID).deviceName("older")
                        .blockedAt(LocalDateTime.of(2026, 11, 15, 10, 0)).build()));

        List<BlockedDeviceDTO> result = deviceService.getBlockedDevices();

        assertThat(result).extracting(BlockedDeviceDTO::getDeviceName).containsExactly("newer", "older");
        assertThat(result.get(0).getId()).isEqualTo(2L);
        assertThat(result.get(0).getBlockedAt())
                .isEqualTo(LocalDateTime.of(2026, 11, 16, 10, 0).atZone(ZoneId.systemDefault()).toInstant());
    }

    @Test
    void unblockDeviceDeletesTheBlock() {
        BlockedDevice blocked = BlockedDevice.builder().id(4L).machineIdHash(MACHINE_ID).deviceName("lab-pc")
                .blockedAt(LocalDateTime.now()).build();
        when(blockedDeviceRepository.findById(4L)).thenReturn(Optional.of(blocked));

        deviceService.unblockDevice(4L);

        verify(blockedDeviceRepository).delete(blocked);
    }

    @Test
    void unblockDeviceThrowsWhenMissing() {
        when(blockedDeviceRepository.findById(99L)).thenReturn(Optional.empty());

        ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class,
                () -> deviceService.unblockDevice(99L));

        assertThat(ex.getMessage()).contains("99");
        verify(blockedDeviceRepository, never()).delete(any(BlockedDevice.class));
    }

    @Test
    void enrollAgentIssuesTokenAndStoresOnlyItsHash() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.of(agentDevice(7L, "lab-pc", MACHINE_ID)));
        when(deviceTokenService.newToken()).thenReturn("plain-token");
        when(deviceRepository.claimDeviceToken(eq(7L), eq(DeviceTokenService.hash("plain-token")), any(LocalDateTime.class)))
                .thenReturn(1);

        AgentRegistrationDTO result = deviceService.enrollAgent(
                new RegisterAgentRequestDTO("lab-pc", "Windows", "Unknown", MACHINE_ID));

        assertThat(result.getId()).isEqualTo(7L);
        assertThat(result.getName()).isEqualTo("lab-pc");
        assertThat(result.getDeviceToken()).isEqualTo("plain-token");
        assertThat(result.toString()).doesNotContain("plain-token");
    }

    @Test
    void enrollAgentOfDeviceThatAlreadyHasTokenThrowsConflict() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.of(agentDevice(7L, "lab-pc", MACHINE_ID)));
        when(deviceTokenService.newToken()).thenReturn("plain-token");
        when(deviceRepository.claimDeviceToken(eq(7L), any(), any(LocalDateTime.class))).thenReturn(0);

        DeviceAlreadyEnrolledException ex = assertThrows(DeviceAlreadyEnrolledException.class, () -> deviceService.enrollAgent(
                new RegisterAgentRequestDTO("lab-pc", "Windows", "Unknown", MACHINE_ID)));

        assertThat(ex.getMessage()).contains("lab-pc").contains("reset");
    }

    @Test
    void enrollAgentOfBlockedMachineIssuesNoToken() {
        when(blockedDeviceRepository.existsByMachineIdHash(MACHINE_ID)).thenReturn(true);

        assertThrows(DeviceBlockedException.class, () -> deviceService.enrollAgent(
                new RegisterAgentRequestDTO("lab-pc", "Windows", "Unknown", MACHINE_ID)));

        verifyNoInteractions(deviceTokenService);
        verify(deviceRepository, never()).claimDeviceToken(anyLong(), any(), any());
    }

    @Test
    void resetDeviceTokenClearsTheToken() {
        when(deviceRepository.findById(7L)).thenReturn(Optional.of(agentDevice(7L, "lab-pc", MACHINE_ID)));

        deviceService.resetDeviceToken(7L);

        verify(deviceRepository).clearDeviceToken(7L);
    }

    @Test
    void resetDeviceTokenOfMissingDeviceThrows() {
        when(deviceRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> deviceService.resetDeviceToken(99L));

        verify(deviceRepository, never()).clearDeviceToken(anyLong());
    }

    @Test
    void registerAgentOfBlockedMachineThrowsWithoutTouchingDevices() {
        when(blockedDeviceRepository.existsByMachineIdHash(MACHINE_ID)).thenReturn(true);

        assertThrows(DeviceBlockedException.class, () -> deviceService.registerAgent(
                new RegisterAgentRequestDTO("lab-pc", "Windows", "Unknown", MACHINE_ID)));

        verifyNoInteractions(deviceRepository, messagingTemplate);
    }

    @Test
    void registerAgentReturnsDeviceWithSameMachineIdEvenAfterRename() {
        Device existing = agentDevice(7L, "renamed-by-admin", MACHINE_ID);
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.of(existing));

        DeviceDTO result = deviceService.registerAgent(
                new RegisterAgentRequestDTO("web-01.local", "Server", "DC1", MACHINE_ID));

        assertThat(result.getId()).isEqualTo(7L);
        assertThat(result.getName()).isEqualTo("renamed-by-admin");
        verify(deviceRepository, never()).findByName(any());
        verify(deviceRepository, never()).saveAndFlush(any(Device.class));
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void registerAgentAdoptsExistingDeviceWithSameNameAndNoMachineId() {
        Device legacy = device(7L, "web-01.local", DeviceStatus.ONLINE);
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("web-01.local")).thenReturn(Optional.of(legacy));
        when(deviceRepository.saveAndFlush(any(Device.class))).thenAnswer(inv -> inv.getArgument(0));

        DeviceDTO result = deviceService.registerAgent(
                new RegisterAgentRequestDTO("web-01.local", "Server", "DC1", MACHINE_ID));

        assertThat(result.getId()).isEqualTo(7L);
        assertThat(legacy.getMachineIdHash()).isEqualTo(MACHINE_ID);
        verify(deviceRepository).saveAndFlush(legacy);
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void registerAgentReturnsDeviceFoundByNameWhenItAlreadyHasThisMachineId() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("race-agent")).thenReturn(Optional.of(agentDevice(50L, "race-agent", MACHINE_ID)));

        DeviceDTO result = deviceService.registerAgent(new RegisterAgentRequestDTO("race-agent", null, null, MACHINE_ID));

        assertThat(result.getId()).isEqualTo(50L);
        verify(deviceRepository, never()).saveAndFlush(any(Device.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void registerAgentWithNameOfAnotherMachineThrowsConflict() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("web-01.local"))
                .thenReturn(Optional.of(agentDevice(7L, "web-01.local", OTHER_MACHINE_ID)));

        assertThrows(DeviceNameAlreadyExistsException.class, () -> deviceService.registerAgent(
                new RegisterAgentRequestDTO("web-01.local", "Server", "DC1", MACHINE_ID)));

        verify(deviceRepository, never()).saveAndFlush(any(Device.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void registerAgentCreatesNewDeviceWhenMachineAndNameUnknown() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("new-agent")).thenReturn(Optional.empty());
        when(deviceRepository.saveAndFlush(any(Device.class))).thenAnswer(inv -> {
            Device d = inv.getArgument(0);
            d.setId(42L);
            return d;
        });

        DeviceDTO result = deviceService.registerAgent(
                new RegisterAgentRequestDTO("new-agent", "Server", "DC2", MACHINE_ID));

        ArgumentCaptor<Device> captor = ArgumentCaptor.forClass(Device.class);
        verify(deviceRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("new-agent");
        assertThat(captor.getValue().getType()).isEqualTo("Server");
        assertThat(captor.getValue().getLocation()).isEqualTo("DC2");
        assertThat(captor.getValue().getStatus()).isEqualTo(DeviceStatus.ONLINE);
        assertThat(captor.getValue().isSimulated()).isFalse();
        assertThat(captor.getValue().getMachineIdHash()).isEqualTo(MACHINE_ID);
        assertThat(result.getId()).isEqualTo(42L);
        assertThat(result.isSimulated()).isFalse();
        verify(messagingTemplate).convertAndSend(eq("/topic/devices"), any(DeviceDTO.class));
    }

    @Test
    void registerAgentFallsBackToDefaultsWhenTypeAndLocationMissing() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("bare-agent")).thenReturn(Optional.empty());
        when(deviceRepository.saveAndFlush(any(Device.class))).thenAnswer(inv -> inv.getArgument(0));

        deviceService.registerAgent(new RegisterAgentRequestDTO("bare-agent", null, null, MACHINE_ID));

        ArgumentCaptor<Device> captor = ArgumentCaptor.forClass(Device.class);
        verify(deviceRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("Agent");
        assertThat(captor.getValue().getLocation()).isEqualTo("Unknown");
    }

    @Test
    void registerAgentReturnsDeviceCreatedByConcurrentRegistration() {
        Device winner = agentDevice(50L, "race-agent", MACHINE_ID);
        when(deviceRepository.findByMachineIdHash(MACHINE_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(deviceRepository.findByName("race-agent")).thenReturn(Optional.empty());
        when(deviceRepository.saveAndFlush(any(Device.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        DeviceDTO result = deviceService.registerAgent(new RegisterAgentRequestDTO("race-agent", null, null, MACHINE_ID));

        assertThat(result.getId()).isEqualTo(50L);
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void registerAgentMapsConcurrentNameClashWithAnotherMachineToConflict() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("race-agent")).thenReturn(Optional.empty());
        when(deviceRepository.existsByName("race-agent")).thenReturn(true);
        when(deviceRepository.saveAndFlush(any(Device.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThrows(DeviceNameAlreadyExistsException.class, () -> deviceService.registerAgent(
                new RegisterAgentRequestDTO("race-agent", null, null, MACHINE_ID)));

        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void registerAgentRethrowsWhenSaveFailsForAnotherReason() {
        when(deviceRepository.findByMachineIdHash(MACHINE_ID)).thenReturn(Optional.empty());
        when(deviceRepository.findByName("broken-agent")).thenReturn(Optional.empty());
        when(deviceRepository.existsByName("broken-agent")).thenReturn(false);
        when(deviceRepository.saveAndFlush(any(Device.class)))
                .thenThrow(new DataIntegrityViolationException("other constraint"));

        assertThrows(DataIntegrityViolationException.class, () -> deviceService.registerAgent(
                new RegisterAgentRequestDTO("broken-agent", null, null, MACHINE_ID)));

        verifyNoInteractions(messagingTemplate);
    }
}
