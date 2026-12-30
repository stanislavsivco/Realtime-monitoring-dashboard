package com.realtime_monitoring_dashboard.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.realtime_monitoring_dashboard.backend.model.Alert;
import com.realtime_monitoring_dashboard.backend.model.AlertSeverity;
import com.realtime_monitoring_dashboard.backend.model.AlertType;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Metric;
import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.AlertRepository;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.MetricRepository;
import com.realtime_monitoring_dashboard.backend.repository.ThresholdRepository;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.security.AuthCookieService;
import com.realtime_monitoring_dashboard.backend.security.JwtService;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "jwt.secret=trend-integration-jwt-secret-that-is-long-enough",
        "agent.api-key=trend-integration-agent-key-that-is-long-enough",
        "admin.password="
})
class TrendIntegrationTest {

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private TrendService trendService;
    @Autowired
    private AlertService alertService;
    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private MetricRepository metricRepository;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private ThresholdRepository thresholdRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;

    private MockMvc mockMvc;
    private Cookie viewer;
    private Device device;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        alertRepository.deleteAll();
        metricRepository.deleteAll();
        thresholdRepository.deleteAll();
        deviceRepository.deleteAll();
        userRepository.deleteAll();

        userRepository.save(User.builder().username("trend-viewer").password("unused").role(Role.VIEWER).build());
        viewer = new Cookie(AuthCookieService.COOKIE_NAME, jwtService.generateToken("trend-viewer", Role.VIEWER.name(), 0));
        device = deviceRepository.save(Device.builder()
                .name("Trend-Server").type("Server").location("DC1").status(DeviceStatus.ONLINE).simulated(false).build());
    }

    private void saveDayOfMetrics(double diskRisePerHour) {
        LocalDateTime now = LocalDateTime.now();
        for (int minutesAgo = 0; minutesAgo < 24 * 60; minutesAgo += 10) {
            double hoursAgo = minutesAgo / 60.0;
            metricRepository.save(Metric.builder().device(device).timestamp(now.minusMinutes(minutesAgo))
                    .cpu(20.0).ram(40.0).disk(74.0 - diskRisePerHour * hoursAgo).build());
        }
    }

    private List<Alert> openTrendAlerts() {
        return alertRepository.findByDeviceIdAndResolvedFalseAndTypeIn(device.getId(), List.of(AlertType.DISK_TREND));
    }

    @Test
    void forecastShowsWhenTheFillingDiskReachesItsLimit() throws Exception {
        saveDayOfMetrics(1.0);

        mockMvc.perform(get("/api/devices/" + device.getId() + "/forecast").cookie(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceId").value(device.getId()))
                .andExpect(jsonPath("$.disk.status").value("RISING"))
                .andExpect(jsonPath("$.disk.currentValue").value(74.0))
                .andExpect(jsonPath("$.disk.limit").value(90.0))
                .andExpect(jsonPath("$.disk.ratePerHour").value(closeTo(1.0, 0.01)))
                .andExpect(jsonPath("$.disk.hoursUntilLimit").value(closeTo(16.0, 0.2)))
                .andExpect(jsonPath("$.disk.samples").value(144))
                .andExpect(jsonPath("$.ram.samples").value(18))
                .andExpect(jsonPath("$.ram.status").value("NOT_ENOUGH_DATA"));
    }

    @Test
    void trendCheckCreatesOneEarlyWarningAndDoesNotRepeatIt() {
        saveDayOfMetrics(1.0);

        trendService.checkTrends();
        trendService.checkTrends();

        List<Alert> alerts = openTrendAlerts();
        assertThat(alerts).hasSize(1);
        assertThat(alerts.get(0).getSeverity()).isEqualTo(AlertSeverity.WARNING);
        assertThat(alerts.get(0).getMessage()).startsWith("Disk on Trend-Server will reach 90 % in about 16 hours");
    }

    @Test
    void statusChangeResolvesLoadAlertsButKeepsTheTrendWarning() {
        saveDayOfMetrics(1.0);
        trendService.checkTrends();
        alertService.createAlert(device, AlertType.LOAD, AlertSeverity.WARNING, "Load on Trend-Server");

        alertService.resolveActiveAlertsForDevice(device);

        assertThat(openTrendAlerts()).hasSize(1);
        assertThat(alertRepository.findByDeviceIdAndResolvedFalseAndTypeIn(device.getId(), List.of(AlertType.LOAD)))
                .isEmpty();
    }

    @Test
    void trendWarningIsResolvedWhenTheDiskStopsFilling() {
        saveDayOfMetrics(1.0);
        trendService.checkTrends();
        metricRepository.deleteAll();

        saveDayOfMetrics(0.0);
        trendService.checkTrends();

        assertThat(openTrendAlerts()).isEmpty();
        assertThat(alertRepository.findAll()).extracting(Alert::isResolved).containsExactly(true);
    }

    @Test
    void flatDiskGivesNoWarning() throws Exception {
        saveDayOfMetrics(0.0);

        trendService.checkTrends();

        assertThat(alertRepository.count()).isZero();
        mockMvc.perform(get("/api/devices/" + device.getId() + "/forecast").cookie(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disk.status").value("STABLE"));
    }

    @Test
    void newDeviceWithoutHistoryHasNotEnoughData() throws Exception {
        mockMvc.perform(get("/api/devices/" + device.getId() + "/forecast").cookie(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disk.status").value("NOT_ENOUGH_DATA"))
                .andExpect(jsonPath("$.disk.samples").value(0))
                .andExpect(jsonPath("$.ram.status").value("NOT_ENOUGH_DATA"));
    }

    @Test
    void forecastOfUnknownDeviceReturns404AndNeedsLogin() throws Exception {
        mockMvc.perform(get("/api/devices/999999/forecast").cookie(viewer))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/devices/" + device.getId() + "/forecast"))
                .andExpect(status().isUnauthorized());
    }
}
