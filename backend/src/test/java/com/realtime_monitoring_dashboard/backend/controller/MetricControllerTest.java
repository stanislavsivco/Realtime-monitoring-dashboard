package com.realtime_monitoring_dashboard.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import com.realtime_monitoring_dashboard.backend.dto.AggregatedMetricsDTO;
import com.realtime_monitoring_dashboard.backend.dto.IngestMetricRequestDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricBucketDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricDTO;
import com.realtime_monitoring_dashboard.backend.dto.MetricRange;
import com.realtime_monitoring_dashboard.backend.dto.MetricSummaryDTO;
import com.realtime_monitoring_dashboard.backend.exception.GlobalExceptionHandler;
import com.realtime_monitoring_dashboard.backend.exception.ResourceNotFoundException;
import com.realtime_monitoring_dashboard.backend.security.DeviceTokenFilter;
import com.realtime_monitoring_dashboard.backend.service.MetricService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MetricControllerTest {

    @Mock
    private MetricService metricService;

    @InjectMocks
    private MetricController metricController;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(metricController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setValidator(new LocalValidatorFactoryBean())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    private static MetricDTO metricDto() {
        return MetricDTO.builder().id(1L).deviceId(1L).timestamp(Instant.parse("2026-09-01T12:00:00Z"))
                .cpu(45.5).ram(60.0).disk(30.0).latencyMs(20)
                .networkInMbps(100.0).networkOutMbps(50.0).build();
    }

    @Test
    void getMetricsUsesDefaultPagingAndReturnsPage() throws Exception {
        when(metricService.getMetricsByDeviceIdPaged(eq(1L), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(metricDto()), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/devices/1/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].networkInMbps").value(100.0));
    }

    @Test
    void getMetricsParsesDateRange() throws Exception {
        when(metricService.getMetricsByDeviceIdPaged(any(Long.class), any(LocalDateTime.class),
                any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        mockMvc.perform(get("/api/devices/1/metrics")
                        .param("startDate", "2026-09-01T00:00:00")
                        .param("endDate", "2026-09-30T23:59:59"))
                .andExpect(status().isOk());

        verify(metricService).getMetricsByDeviceIdPaged(eq(1L),
                eq(LocalDateTime.of(2026, 9, 1, 0, 0, 0)),
                eq(LocalDateTime.of(2026, 9, 30, 23, 59, 59)),
                any(Pageable.class));
    }

    @Test
    void getMetricsWithInvalidDateReturns400() throws Exception {
        mockMvc.perform(get("/api/devices/1/metrics").param("startDate", "yesterday"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(metricService);
    }

    @Test
    void getLatestMetricReturnsMetric() throws Exception {
        when(metricService.getLatestMetricByDeviceId(1L)).thenReturn(metricDto());

        mockMvc.perform(get("/api/devices/1/metrics/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ram").value(60.0));
    }

    @Test
    void getLatestMetricReturns404WhenMissing() throws Exception {
        when(metricService.getLatestMetricByDeviceId(99L))
                .thenThrow(new ResourceNotFoundException("Device with ID 99 does not have any metrics or does not exist"));

        mockMvc.perform(get("/api/devices/99/metrics/latest"))
                .andExpect(status().isNotFound());
    }

    @Test
    void analyticsReturnsSummary() throws Exception {
        MetricSummaryDTO summary = MetricSummaryDTO.builder()
                .avgCpu(40.0).maxCpu(90.0).minCpu(10.0).avgLatencyMs(35.0).build();
        when(metricService.getMetricSummary(eq(1L), isNull(), isNull())).thenReturn(summary);

        mockMvc.perform(get("/api/devices/1/analytics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avgCpu").value(40.0));
    }

    @Test
    void aggregatedMetricsReturnBucketsForTheRange() throws Exception {
        AggregatedMetricsDTO aggregated = AggregatedMetricsDTO.builder()
                .deviceId(1L).range("6h").bucketSeconds(60)
                .from(Instant.parse("2026-09-01T06:00:00Z")).to(Instant.parse("2026-09-01T12:00:00Z"))
                .buckets(List.of(MetricBucketDTO.builder()
                        .timestamp(Instant.parse("2026-09-01T11:59:00Z")).samples(6).avgCpu(42.5).maxCpu(91.0).build()))
                .build();
        when(metricService.getAggregatedMetrics(1L, MetricRange.SIX_HOURS)).thenReturn(aggregated);

        mockMvc.perform(get("/api/devices/1/metrics/aggregated").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range").value("6h"))
                .andExpect(jsonPath("$.bucketSeconds").value(60))
                .andExpect(jsonPath("$.buckets[0].samples").value(6))
                .andExpect(jsonPath("$.buckets[0].avgCpu").value(42.5))
                .andExpect(jsonPath("$.buckets[0].maxCpu").value(91.0));
    }

    @Test
    void aggregatedMetricsAcceptRangeInUpperCase() throws Exception {
        mockMvc.perform(get("/api/devices/1/metrics/aggregated").param("range", "7D"))
                .andExpect(status().isOk());

        verify(metricService).getAggregatedMetrics(1L, MetricRange.SEVEN_DAYS);
    }

    @Test
    void aggregatedMetricsRejectUnknownRange() throws Exception {
        mockMvc.perform(get("/api/devices/1/metrics/aggregated").param("range", "1y"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("range must be one of 6h, 24h, 7d"));

        verifyNoInteractions(metricService);
    }

    @Test
    void aggregatedMetricsWithoutRangeReturns400() throws Exception {
        mockMvc.perform(get("/api/devices/1/metrics/aggregated"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Parameter 'range' is required"));

        verifyNoInteractions(metricService);
    }

    @Test
    void aggregatedMetricsForMissingDeviceReturn404() throws Exception {
        when(metricService.getAggregatedMetrics(99L, MetricRange.ONE_DAY))
                .thenThrow(new ResourceNotFoundException("Device with ID 99 does not exist"));

        mockMvc.perform(get("/api/devices/99/metrics/aggregated").param("range", "24h"))
                .andExpect(status().isNotFound());
    }

    @Test
    void ingestValidMetricReturns201() throws Exception {
        String body = """
                {"deviceId": 1, "cpu": 45.5, "ram": 60.0, "disk": 30.0, "latencyMs": 20,
                 "networkInMbps": 100.0, "networkOutMbps": 50.0}
                """;

        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        verify(metricService).saveMetric(any(IngestMetricRequestDTO.class));
    }

    @Test
    void ingestWithoutDeviceIdAndWithoutTokenReturns400() throws Exception {
        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("deviceId is required when no device token is sent"));

        verifyNoInteractions(metricService);
    }

    @Test
    void ingestWithDeviceTokenSavesMetricForTheTokenDevice() throws Exception {
        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON)
                        .requestAttr(DeviceTokenFilter.DEVICE_ID_ATTRIBUTE, 5L)
                        .content("{\"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<IngestMetricRequestDTO> captor = ArgumentCaptor.forClass(IngestMetricRequestDTO.class);
        verify(metricService).saveMetric(captor.capture());
        assertThat(captor.getValue().getDeviceId()).isEqualTo(5L);
    }

    @Test
    void ingestWithDeviceTokenOfAnotherDeviceReturns403() throws Exception {
        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON)
                        .requestAttr(DeviceTokenFilter.DEVICE_ID_ATTRIBUTE, 5L)
                        .content("{\"deviceId\": 7, \"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("deviceId does not match the device token"));

        verifyNoInteractions(metricService);
    }

    @Test
    void ingestForUnknownDeviceReturns404() throws Exception {
        when(metricService.saveMetric(any(IngestMetricRequestDTO.class)))
                .thenThrow(new ResourceNotFoundException("Device with ID 99 does not exist"));
        String body = """
                {"deviceId": 99, "cpu": 10.0, "ram": 10.0, "disk": 10.0}
                """;

        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
    }

    @Test
    void ingestWithMalformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(metricService);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"deviceId\": 0, \"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0}                  | deviceId",
            "{\"deviceId\": 1, \"ram\": 10.0, \"disk\": 10.0}                                 | cpu",
            "{\"deviceId\": 1, \"cpu\": -5.0, \"ram\": 10.0, \"disk\": 10.0}                  | cpu",
            "{\"deviceId\": 1, \"cpu\": 100.1, \"ram\": 10.0, \"disk\": 10.0}                 | cpu",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"disk\": 10.0}                                 | ram",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"ram\": 250.0, \"disk\": 10.0}                 | ram",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"ram\": 10.0}                                  | disk",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"ram\": 10.0, \"disk\": -1.0}                  | disk",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0, \"latencyMs\": -1} | latencyMs",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0, \"networkInMbps\": -3.0} | networkInMbps",
            "{\"deviceId\": 1, \"cpu\": 10.0, \"ram\": 10.0, \"disk\": 10.0, \"networkOutMbps\": -3.0} | networkOutMbps"
    })
    void ingestWithInvalidValueReturns400AndDoesNotSave(String body, String field) throws Exception {
        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors." + field).exists());

        verifyNoInteractions(metricService);
    }

    @Test
    void ingestAcceptsBoundaryValuesAndMissingOptionalFields() throws Exception {
        String body = """
                {"deviceId": 1, "cpu": 0.0, "ram": 100.0, "disk": 100.0,
                 "latencyMs": null, "networkInMbps": null, "networkOutMbps": null}
                """;

        mockMvc.perform(post("/api/devices/ingest").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        verify(metricService).saveMetric(any(IngestMetricRequestDTO.class));
    }

    @Test
    void getMetricsWithStartAfterEndReturns400() throws Exception {
        when(metricService.getMetricsByDeviceIdPaged(any(Long.class), any(LocalDateTime.class),
                any(LocalDateTime.class), any(Pageable.class)))
                .thenThrow(new IllegalArgumentException("startDate must not be after endDate"));

        mockMvc.perform(get("/api/devices/1/metrics")
                        .param("startDate", "2026-09-30T00:00:00")
                        .param("endDate", "2026-09-01T00:00:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("startDate must not be after endDate"));

        verify(metricService, never()).getMetricSummary(any(Long.class), any(LocalDateTime.class), any(LocalDateTime.class));
    }
}
