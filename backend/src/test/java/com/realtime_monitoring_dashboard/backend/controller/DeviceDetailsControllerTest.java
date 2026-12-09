package com.realtime_monitoring_dashboard.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsDTO;
import com.realtime_monitoring_dashboard.backend.dto.DeviceDetailsRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.DiskInfoDTO;
import com.realtime_monitoring_dashboard.backend.exception.GlobalExceptionHandler;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.security.DeviceTokenFilter;
import com.realtime_monitoring_dashboard.backend.service.DeviceDetailsService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceDetailsControllerTest {

    private static final String VALID_BODY = """
            {"deviceId": 5, "osName": "Windows", "osRelease": "11", "osVersion": "10.0.26200",
             "architecture": "AMD64", "cpuLogicalCores": 16, "cpuPhysicalCores": 8,
             "ramTotalBytes": 17179869184,
             "disks": [{"mountpoint": "C:\\\\", "totalBytes": 512000000000}],
             "bootTime": "2026-12-01T08:00:00Z", "ipAddress": "192.168.1.20",
             "agentVersion": "1.1.0", "pythonVersion": "3.13.1"}
            """;

    @Mock
    private DeviceDetailsService deviceDetailsService;

    @InjectMocks
    private DeviceDetailsController deviceDetailsController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(deviceDetailsController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(new LocalValidatorFactoryBean())
                .build();
    }

    @Test
    void saveDetailsPassesRequestToServiceAndReturns204() throws Exception {
        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isNoContent());

        ArgumentCaptor<DeviceDetailsRequestDTO> captor = ArgumentCaptor.forClass(DeviceDetailsRequestDTO.class);
        verify(deviceDetailsService).saveDetails(captor.capture());
        DeviceDetailsRequestDTO request = captor.getValue();
        assertThat(request.getDeviceId()).isEqualTo(5L);
        assertThat(request.getDisks()).containsExactly(new DiskInfoDTO("C:\\", 512_000_000_000L));
        assertThat(request.getBootTime()).isEqualTo(Instant.parse("2026-12-01T08:00:00Z"));
    }

    @Test
    void saveDetailsWithoutRequiredFieldsReturns400WithFieldErrors() throws Exception {
        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.osName").exists())
                .andExpect(jsonPath("$.fieldErrors.cpuLogicalCores").exists())
                .andExpect(jsonPath("$.fieldErrors.ramTotalBytes").exists())
                .andExpect(jsonPath("$.fieldErrors.disks").exists())
                .andExpect(jsonPath("$.fieldErrors.bootTime").exists());

        verifyNoInteractions(deviceDetailsService);
    }

    @Test
    void saveDetailsWithInvalidDiskReturns400() throws Exception {
        String body = VALID_BODY.replace("\"totalBytes\": 512000000000", "\"totalBytes\": -1");

        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(deviceDetailsService);
    }

    @Test
    void saveDetailsWithUnparsableBootTimeReturns400() throws Exception {
        String body = VALID_BODY.replace("2026-12-01T08:00:00Z", "yesterday");

        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(deviceDetailsService);
    }

    @Test
    void saveDetailsWithDeviceTokenUsesTheTokenDevice() throws Exception {
        String body = VALID_BODY.replace("\"deviceId\": 5, ", "");

        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON)
                        .requestAttr(DeviceTokenFilter.DEVICE_ID_ATTRIBUTE, 9L).content(body))
                .andExpect(status().isNoContent());

        ArgumentCaptor<DeviceDetailsRequestDTO> captor = ArgumentCaptor.forClass(DeviceDetailsRequestDTO.class);
        verify(deviceDetailsService).saveDetails(captor.capture());
        assertThat(captor.getValue().getDeviceId()).isEqualTo(9L);
    }

    @Test
    void saveDetailsWithDeviceTokenOfAnotherDeviceReturns403() throws Exception {
        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON)
                        .requestAttr(DeviceTokenFilter.DEVICE_ID_ATTRIBUTE, 9L).content(VALID_BODY))
                .andExpect(status().isForbidden());

        verifyNoInteractions(deviceDetailsService);
    }

    @Test
    void saveDetailsWithoutDeviceIdAndWithoutTokenReturns400() throws Exception {
        String body = VALID_BODY.replace("\"deviceId\": 5, ", "");

        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("deviceId is required when no device token is sent"));

        verifyNoInteractions(deviceDetailsService);
    }

    @Test
    void saveDetailsForUnknownDeviceReturns404() throws Exception {
        doThrow(new ResourceNotFoundException("Device with ID 5 does not exist"))
                .when(deviceDetailsService).saveDetails(any());

        mockMvc.perform(put("/api/devices/details").contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Device with ID 5 does not exist"));
    }

    @Test
    void getDetailsReturnsDetails() throws Exception {
        when(deviceDetailsService.getDetails(5L)).thenReturn(DeviceDetailsDTO.builder()
                .deviceId(5L).osName("Linux").cpuLogicalCores(4).ramTotalBytes(8_589_934_592L)
                .disks(List.of(new DiskInfoDTO("/", 100L)))
                .bootTime(Instant.parse("2026-12-01T08:00:00Z"))
                .updatedAt(Instant.parse("2026-12-08T10:00:00Z"))
                .build());

        mockMvc.perform(get("/api/devices/5/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceId").value(5))
                .andExpect(jsonPath("$.osName").value("Linux"))
                .andExpect(jsonPath("$.disks[0].mountpoint").value("/"))
                .andExpect(jsonPath("$.bootTime").value("2026-12-01T08:00:00Z"));
    }

    @Test
    void getDetailsOfDeviceWithoutDetailsReturns404() throws Exception {
        when(deviceDetailsService.getDetails(5L))
                .thenThrow(new ResourceNotFoundException("Device with ID 5 has not reported its details yet"));

        mockMvc.perform(get("/api/devices/5/details"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Device with ID 5 has not reported its details yet"));
    }

    @Test
    void getDetailsWithNonNumericIdReturns400() throws Exception {
        mockMvc.perform(get("/api/devices/abc/details"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(deviceDetailsService);
    }
}
