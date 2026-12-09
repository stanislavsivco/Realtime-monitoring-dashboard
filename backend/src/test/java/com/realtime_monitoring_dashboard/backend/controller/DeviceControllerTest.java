package com.realtime_monitoring_dashboard.backend.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import com.realtime_monitoring_dashboard.backend.dto.AgentRegistrationDTO;
import com.realtime_monitoring_dashboard.backend.dto.BlockedDeviceDTO;
import com.realtime_monitoring_dashboard.backend.dto.CreateDeviceRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDTO;
import com.realtime_monitoring_dashboard.backend.dto.RegisterAgentRequestDTO;
import com.realtime_monitoring_dashboard.backend.exception.DeviceAlreadyEnrolledException;
import com.realtime_monitoring_dashboard.backend.exception.DeviceBlockedException;
import com.realtime_monitoring_dashboard.backend.exception.DeviceNameAlreadyExistsException;
import com.realtime_monitoring_dashboard.backend.exception.GlobalExceptionHandler;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.service.DeviceService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceControllerTest {

    private static final String VALID_BODY = """
            {"name": "Server-1", "type": "Server", "location": "Kosice"}
            """;
    private static final String MACHINE_ID = "0123456789abcdef".repeat(4);

    @Mock
    private DeviceService deviceService;

    @InjectMocks
    private DeviceController deviceController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(deviceController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(new LocalValidatorFactoryBean())
                .build();
    }

    private static DeviceDTO dto(Long id, String name) {
        return DeviceDTO.builder().id(id).name(name).type("Server").location("Kosice")
                .status(DeviceStatus.ONLINE).build();
    }

    @Test
    void getAllDevicesReturnsJsonArray() throws Exception {
        when(deviceService.getAllDevices()).thenReturn(List.of(dto(1L, "A"), dto(2L, "B")));

        mockMvc.perform(get("/api/devices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("A"))
                .andExpect(jsonPath("$[1].name").value("B"));
    }

    @Test
    void getDeviceByIdReturnsDevice() throws Exception {
        when(deviceService.getDeviceById(1L)).thenReturn(dto(1L, "Server-1"));

        mockMvc.perform(get("/api/devices/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.name").value("Server-1"));
    }

    @Test
    void getDeviceByIdReturns404JsonWhenMissing() throws Exception {
        when(deviceService.getDeviceById(99L))
                .thenThrow(new ResourceNotFoundException("Device with ID 99 does not exist"));

        mockMvc.perform(get("/api/devices/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Device with ID 99 does not exist"));
    }

    @Test
    void getDeviceByIdWithNonNumericIdReturns400() throws Exception {
        mockMvc.perform(get("/api/devices/abc"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(deviceService);
    }

    @Test
    void createDevicePassesRequestToServiceAndReturns201WithDevice() throws Exception {
        when(deviceService.createDevice(any(CreateDeviceRequestDTO.class))).thenReturn(dto(10L, "Server-1"));

        mockMvc.perform(post("/api/devices").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10));

        verify(deviceService).createDevice(any(CreateDeviceRequestDTO.class));
    }

    @Test
    void createDeviceWithInvalidBodyReturns400WithFieldErrors() throws Exception {
        String invalid = """
                {"name": "", "type": "", "location": "   "}
                """;

        mockMvc.perform(post("/api/devices").contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.name").exists())
                .andExpect(jsonPath("$.fieldErrors.type").exists())
                .andExpect(jsonPath("$.fieldErrors.location").exists());

        verifyNoInteractions(deviceService);
    }

    @Test
    void createDeviceIgnoresStatusSentByClient() throws Exception {
        String body = """
                {"name": "n", "type": "t", "location": "l", "status": "BROKEN"}
                """;
        when(deviceService.createDevice(any(CreateDeviceRequestDTO.class))).thenReturn(dto(1L, "n"));

        mockMvc.perform(post("/api/devices").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }

    @Test
    void createDeviceWithMalformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/devices").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(deviceService);
    }

    @Test
    void updateDeviceReturnsUpdatedDevice() throws Exception {
        when(deviceService.updateDevice(any(Long.class), any(CreateDeviceRequestDTO.class)))
                .thenReturn(dto(5L, "Server-1"));

        mockMvc.perform(put("/api/devices/5").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(5));
    }

    @Test
    void updateDeviceReturns404WhenMissing() throws Exception {
        when(deviceService.updateDevice(any(Long.class), any(CreateDeviceRequestDTO.class)))
                .thenThrow(new ResourceNotFoundException("Device with ID 99 does not exist"));

        mockMvc.perform(put("/api/devices/99").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteDeviceReturns204() throws Exception {
        mockMvc.perform(delete("/api/devices/3"))
                .andExpect(status().isNoContent());

        verify(deviceService).deleteDevice(3L);
    }

    @Test
    void deleteDeviceReturns404WhenMissing() throws Exception {
        doThrow(new ResourceNotFoundException("Device with ID 99 does not exist"))
                .when(deviceService).deleteDevice(99L);

        mockMvc.perform(delete("/api/devices/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Device with ID 99 does not exist"));
    }

    @Test
    void createDeviceWithTakenNameReturns409() throws Exception {
        when(deviceService.createDevice(any(CreateDeviceRequestDTO.class)))
                .thenThrow(new DeviceNameAlreadyExistsException("Device with name 'Server-1' already exists"));

        mockMvc.perform(post("/api/devices").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Device with name 'Server-1' already exists"));
    }

    @Test
    void registerAgentReturnsDevice() throws Exception {
        when(deviceService.enrollAgent(any(RegisterAgentRequestDTO.class))).thenReturn(new AgentRegistrationDTO(7L, "agent-01", "token-for-7"));
        String body = """
                {"hostname": "agent-01", "type": "Server", "location": "DC1", "machineId": "%s"}
                """.formatted(MACHINE_ID);

        mockMvc.perform(post("/api/devices/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.deviceToken").value("token-for-7"));

        verify(deviceService).enrollAgent(any(RegisterAgentRequestDTO.class));
    }

    @Test
    void registerAgentWithBlankHostnameReturns400() throws Exception {
        String body = """
                {"hostname": "  ", "machineId": "%s"}
                """.formatted(MACHINE_ID);

        mockMvc.perform(post("/api/devices/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.hostname").exists());

        verifyNoInteractions(deviceService);
    }

    @Test
    void registerAgentWithoutTypeOrLocationIsAccepted() throws Exception {
        when(deviceService.enrollAgent(any(RegisterAgentRequestDTO.class))).thenReturn(new AgentRegistrationDTO(8L, "bare-agent", "token-for-8"));
        String body = """
                {"hostname": "bare-agent", "machineId": "%s"}
                """.formatted(MACHINE_ID);

        mockMvc.perform(post("/api/devices/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    void registerAgentWithoutMachineIdReturns400() throws Exception {
        String body = """
                {"hostname": "old-agent", "type": "Server", "location": "DC1"}
                """;

        mockMvc.perform(post("/api/devices/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.machineId").exists());

        verifyNoInteractions(deviceService);
    }

    @Test
    void registerAgentOfBlockedDeviceReturns403WithMessage() throws Exception {
        when(deviceService.enrollAgent(any(RegisterAgentRequestDTO.class)))
                .thenThrow(new DeviceBlockedException("This device was deleted by an administrator"));
        String body = """
                {"hostname": "agent-01", "machineId": "%s"}
                """.formatted(MACHINE_ID);

        mockMvc.perform(post("/api/devices/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("This device was deleted by an administrator"));
    }

    @Test
    void registerAgentOfAlreadyEnrolledDeviceReturns409WithMessage() throws Exception {
        when(deviceService.enrollAgent(any(RegisterAgentRequestDTO.class)))
                .thenThrow(new DeviceAlreadyEnrolledException("Device 'agent-01' already has a device token"));
        String body = """
                {"hostname": "agent-01", "machineId": "%s"}
                """.formatted(MACHINE_ID);

        mockMvc.perform(post("/api/devices/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Device 'agent-01' already has a device token"));
    }

    @Test
    void resetDeviceTokenReturns204() throws Exception {
        mockMvc.perform(post("/api/devices/5/reset-token"))
                .andExpect(status().isNoContent());

        verify(deviceService).resetDeviceToken(5L);
    }

    @Test
    void resetDeviceTokenReturns404WhenMissing() throws Exception {
        doThrow(new ResourceNotFoundException("Device with ID 99 does not exist"))
                .when(deviceService).resetDeviceToken(99L);

        mockMvc.perform(post("/api/devices/99/reset-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    void getBlockedDevicesReturnsJsonArray() throws Exception {
        when(deviceService.getBlockedDevices()).thenReturn(List.of(
                BlockedDeviceDTO.builder().id(4L).deviceName("lab-pc-1a2b3c4d")
                        .blockedAt(Instant.parse("2026-11-16T10:15:30Z")).build()));

        mockMvc.perform(get("/api/devices/blocked"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(4))
                .andExpect(jsonPath("$[0].deviceName").value("lab-pc-1a2b3c4d"))
                .andExpect(jsonPath("$[0].blockedAt").value("2026-11-16T10:15:30Z"))
                .andExpect(jsonPath("$[0].machineIdHash").doesNotExist());

        verify(deviceService, never()).getDeviceById(any(Long.class));
    }

    @Test
    void unblockDeviceReturns204() throws Exception {
        mockMvc.perform(delete("/api/devices/blocked/4"))
                .andExpect(status().isNoContent());

        verify(deviceService).unblockDevice(4L);
        verify(deviceService, never()).deleteDevice(any(Long.class));
    }

    @Test
    void unblockDeviceReturns404WhenMissing() throws Exception {
        doThrow(new ResourceNotFoundException("Blocked device with ID 99 does not exist"))
                .when(deviceService).unblockDevice(99L);

        mockMvc.perform(delete("/api/devices/blocked/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Blocked device with ID 99 does not exist"));
    }

    @Test
    void unexpectedServiceErrorReturnsGeneric500WithoutLeakingDetails() throws Exception {
        when(deviceService.getAllDevices()).thenThrow(new IllegalStateException("db password is hunter2"));

        mockMvc.perform(get("/api/devices"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("An unexpected error occurred on the server"));
    }
}
