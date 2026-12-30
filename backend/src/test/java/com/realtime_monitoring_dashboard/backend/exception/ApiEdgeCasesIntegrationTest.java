package com.realtime_monitoring_dashboard.backend.exception;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.realtime_monitoring_dashboard.backend.model.Alert;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.AlertRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.security.AuthCookieService;
import com.realtime_monitoring_dashboard.backend.security.JwtService;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "jwt.secret=api-edge-cases-jwt-secret-that-is-long-enough",
        "agent.api-key=api-edge-cases-agent-key-that-is-long-enough",
        "admin.password=",
        "rate-limit.login-per-minute=1000",
        "rate-limit.register-per-hour=1000"
})
class ApiEdgeCasesIntegrationTest {

    private static final LocalDateTime OLD = LocalDateTime.of(2026, 1, 1, 12, 0);
    private static final LocalDateTime RECENT = LocalDateTime.of(2026, 3, 1, 12, 0);

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private MetricRepository metricRepository;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private JwtService jwtService;

    private MockMvc mockMvc;
    private String adminToken;
    private Device device;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        alertRepository.deleteAll();
        metricRepository.deleteAll();
        deviceRepository.deleteAll();
        userRepository.deleteAll();

        userRepository.save(User.builder().username("edge-admin").password("unused").role(Role.ADMIN).build());
        adminToken = jwtService.generateToken("edge-admin", Role.ADMIN.name(), 0);

        device = deviceRepository.save(Device.builder()
                .name("Edge-Server").type("Server").location("DC1").status(DeviceStatus.ONLINE).simulated(false).build());
        metricRepository.save(metricAt(OLD));
        metricRepository.save(metricAt(RECENT));
    }

    private Metric metricAt(LocalDateTime timestamp) {
        return Metric.builder().device(device).timestamp(timestamp).cpu(10.0).ram(10.0).disk(10.0).build();
    }

    private String metricsPath() {
        return "/api/devices/" + device.getId() + "/metrics";
    }

    private RequestPostProcessor admin() {
        return request -> {
            request.setCookies(new Cookie(AuthCookieService.COOKIE_NAME, adminToken));
            return csrf().postProcessRequest(request);
        };
    }

    @Test
    void onlyStartDateFiltersMetrics() throws Exception {
        mockMvc.perform(get(metricsPath()).param("startDate", "2026-02-01T00:00:00")
                        .with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].timestamp").value(startsWith("2026-03-01")));
    }

    @Test
    void onlyEndDateFiltersMetrics() throws Exception {
        mockMvc.perform(get(metricsPath()).param("endDate", "2026-02-01T00:00:00")
                        .with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].timestamp").value(startsWith("2026-01-01")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/metrics", "/analytics", "/metrics/aggregated?range=6h", "/forecast"})
    void missingDeviceReturns404(String suffix) throws Exception {
        mockMvc.perform(get("/api/devices/999999" + suffix).with(admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void aggregatedMetricsCountOnlyRecentMetricsOfTheRange() throws Exception {
        LocalDateTime minuteStart = LocalDateTime.now().withSecond(0).withNano(0).minusMinutes(5);
        metricRepository.save(metricAt(minuteStart.plusSeconds(10)));
        metricRepository.save(metricAt(minuteStart.plusSeconds(20)));

        mockMvc.perform(get(metricsPath() + "/aggregated").param("range", "6h").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range").value("6h"))
                .andExpect(jsonPath("$.bucketSeconds").value(60))
                .andExpect(jsonPath("$.buckets.length()").value(1))
                .andExpect(jsonPath("$.buckets[0].samples").value(2))
                .andExpect(jsonPath("$.buckets[0].avgCpu").value(10.0))
                .andExpect(jsonPath("$.buckets[0].timestamp")
                        .value(minuteStart.atZone(ZoneId.systemDefault()).toInstant().toString()));
    }

    @Test
    void aggregatedMetricsWithoutRangeReturn400() throws Exception {
        mockMvc.perform(get(metricsPath() + "/aggregated").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Parameter 'range' is required"));
    }

    @Test
    void unknownSortOnMetricsReturns400() throws Exception {
        mockMvc.perform(get(metricsPath()).param("sort", "foo").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void unknownSortOnAlertsReturns400() throws Exception {
        mockMvc.perform(get("/api/alerts").param("sort", "foo").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void alertsListShowsDeviceNameWithoutOpenSessionInView() throws Exception {
        alertRepository.save(Alert.builder()
                .device(device).severity(AlertSeverity.CRITICAL).message("CPU high")
                .timestamp(RECENT).resolved(false).build());

        mockMvc.perform(get("/api/alerts").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].deviceId").value(device.getId()))
                .andExpect(jsonPath("$.content[0].deviceName").value("Edge-Server"));
    }

    @Test
    void alertsCanBeFilteredByDevice() throws Exception {
        Device other = deviceRepository.save(Device.builder()
                .name("Other-Server").type("Server").location("DC2").status(DeviceStatus.ONLINE).simulated(false).build());
        alertRepository.save(Alert.builder()
                .device(device).severity(AlertSeverity.WARNING).message("RAM high")
                .timestamp(RECENT).resolved(false).build());
        alertRepository.save(Alert.builder()
                .device(other).severity(AlertSeverity.CRITICAL).message("CPU high")
                .timestamp(RECENT).resolved(false).build());

        mockMvc.perform(get("/api/alerts").param("deviceId", device.getId().toString()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].deviceName").value("Edge-Server"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5"})
    void alertsFilterRejectsDeviceIdThatIsNotPositive(String deviceId) throws Exception {
        mockMvc.perform(get("/api/alerts").param("deviceId", deviceId).with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void alertsOfUnknownDeviceReturn404() throws Exception {
        mockMvc.perform(get("/api/alerts").param("deviceId", "999999").with(admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Device with ID 999999 does not exist"));
    }

    @Test
    void validSortStillWorks() throws Exception {
        mockMvc.perform(get(metricsPath()).param("sort", "timestamp,asc").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].timestamp").value(startsWith("2026-01-01")));
        mockMvc.perform(get("/api/alerts").param("sort", "timestamp,asc").with(admin()))
                .andExpect(status().isOk());
    }

    @Test
    void wrongContentTypeReturns415() throws Exception {
        mockMvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415));
    }

    @Test
    void unsupportedAcceptReturns406AsJson() throws Exception {
        mockMvc.perform(get("/api/devices").accept(MediaType.APPLICATION_XML)
                        .with(admin()))
                .andExpect(status().isNotAcceptable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(406));
    }

    @Test
    void validationErrorIsReturnedAsJsonEvenWithOtherAccept() throws Exception {
        mockMvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")
                        .accept(MediaType.APPLICATION_XML))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    @Test
    void createdDeviceIsRealAndOfflineEvenIfClientSendsStatus() throws Exception {
        mockMvc.perform(post("/api/devices").with(admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "New-Router", "type": "Router", "location": "KE", "status": "CRITICAL"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OFFLINE"))
                .andExpect(jsonPath("$.simulated").value(false));
    }

    @Test
    void updatingDeviceKeepsItsStatusEvenIfClientSendsOne() throws Exception {
        mockMvc.perform(put("/api/devices/" + device.getId()).with(admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Renamed", "type": "Server", "location": "DC2", "status": "CRITICAL"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed"))
                .andExpect(jsonPath("$.status").value("ONLINE"));
    }
}