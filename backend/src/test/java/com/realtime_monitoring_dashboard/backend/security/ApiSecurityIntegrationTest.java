package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.realtime_monitoring_dashboard.backend.controller.DeviceController;
import com.realtime_monitoring_dashboard.backend.dto.IngestMetricRequestDTO;
import com.realtime_monitoring_dashboard.backend.model.Device;
import com.realtime_monitoring_dashboard.backend.model.DeviceStatus;
import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.service.AlertService;
import com.realtime_monitoring_dashboard.backend.service.AuthService;
import com.realtime_monitoring_dashboard.backend.service.DeviceDetailsService;
import com.realtime_monitoring_dashboard.backend.service.DeviceService;
import com.realtime_monitoring_dashboard.backend.service.MetricService;
import com.realtime_monitoring_dashboard.backend.service.ThresholdService;
import com.realtime_monitoring_dashboard.backend.service.UserService;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@SpringBootTest(properties = {
        "jwt.secret=" + ApiSecurityIntegrationTest.JWT_SECRET,
        "agent.api-key=" + ApiSecurityIntegrationTest.AGENT_KEY,
        "admin.password=",
        "rate-limit.login-per-minute=1000",
        "rate-limit.register-per-hour=1000"
})
class ApiSecurityIntegrationTest {

    static final String JWT_SECRET = "security-it-jwt-secret-that-is-long-enough";
    static final String AGENT_KEY = "security-it-agent-key-that-is-long-enough";
    private static final String FOREIGN_SECRET = "another-secret-that-is-long-enough-xx";

    private static final String ADMIN_USERNAME = "sec-admin";
    private static final String VIEWER_USERNAME = "sec-viewer";

    private static final String LOGIN_BODY = """
            {"username": "someone", "password": "password123"}
            """;
    private static final String REGISTER_BODY = """
            {"username": "new.user", "password": "password123"}
            """;
    private static final String DEVICE_BODY = """
            {"name": "Router-1", "type": "Router", "location": "Kosice"}
            """;
    private static final String THRESHOLD_BODY = """
            {"cpuWarning": 70, "cpuCritical": 90, "ramWarning": 70, "ramCritical": 90,
             "diskWarning": 70, "diskCritical": 90, "latencyWarningMs": 100, "latencyCriticalMs": 200}
            """;
    private static final String PASSWORD_BODY = """
            {"currentPassword": "old-password-1", "newPassword": "new-password-2"}
            """;
    private static final String ROLE_BODY = """
            {"role": "VIEWER"}
            """;
    private static final String AGENT_REGISTER_BODY = """
            {"hostname": "host-1", "type": "Server", "location": "DC1",
             "machineId": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}
            """;
    private static final String INGEST_BODY = """
            {"deviceId": 1, "cpu": 10, "ram": 20, "disk": 30}
            """;
    private static final String DETAILS_BODY = """
            {"deviceId": 1, "osName": "Linux", "cpuLogicalCores": 4, "ramTotalBytes": 8589934592,
             "disks": [], "bootTime": "2026-12-01T08:00:00Z"}
            """;

    private enum Access { PUBLIC, AGENT, AUTHENTICATED, ADMIN }

    private enum BadCredential {
        MALFORMED_TOKEN, FOREIGN_SECRET_TOKEN, EXPIRED_TOKEN, UNKNOWN_USER_TOKEN, BASIC_SCHEME, VALID_TOKEN_AS_BEARER_HEADER
    }

    private record Endpoint(HttpMethod method, String template, Access access, String body) {

        String path() {
            return template.replace("{id}", "1");
        }

        String key() {
            return method.name() + " " + template;
        }

        @Override
        public String toString() {
            return key() + " [" + access + "]";
        }
    }

    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint(HttpMethod.POST, "/api/auth/login", Access.PUBLIC, LOGIN_BODY),
            new Endpoint(HttpMethod.POST, "/api/auth/register", Access.PUBLIC, REGISTER_BODY),
            new Endpoint(HttpMethod.POST, "/api/auth/logout", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/auth/me", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.PUT, "/api/auth/password", Access.AUTHENTICATED, PASSWORD_BODY),
            new Endpoint(HttpMethod.GET, "/api/auth/csrf", Access.PUBLIC, null),
            new Endpoint(HttpMethod.GET, "/api/devices", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.POST, "/api/devices", Access.ADMIN, DEVICE_BODY),
            new Endpoint(HttpMethod.PUT, "/api/devices/{id}", Access.ADMIN, DEVICE_BODY),
            new Endpoint(HttpMethod.DELETE, "/api/devices/{id}", Access.ADMIN, null),
            new Endpoint(HttpMethod.GET, "/api/devices/blocked", Access.ADMIN, null),
            new Endpoint(HttpMethod.DELETE, "/api/devices/blocked/{id}", Access.ADMIN, null),
            new Endpoint(HttpMethod.POST, "/api/devices/{id}/reset-token", Access.ADMIN, null),
            new Endpoint(HttpMethod.POST, "/api/devices/register", Access.AGENT, AGENT_REGISTER_BODY),
            new Endpoint(HttpMethod.POST, "/api/devices/ingest", Access.AGENT, INGEST_BODY),
            new Endpoint(HttpMethod.PUT, "/api/devices/details", Access.AGENT, DETAILS_BODY),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/details", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/metrics", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/metrics/latest", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/metrics/aggregated", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/analytics", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/forecast", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.GET, "/api/devices/{id}/thresholds", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.PUT, "/api/devices/{id}/thresholds", Access.ADMIN, THRESHOLD_BODY),
            new Endpoint(HttpMethod.GET, "/api/alerts", Access.AUTHENTICATED, null),
            new Endpoint(HttpMethod.PATCH, "/api/alerts/{id}/acknowledge", Access.ADMIN, null),
            new Endpoint(HttpMethod.PATCH, "/api/alerts/{id}/resolve", Access.ADMIN, null),
            new Endpoint(HttpMethod.GET, "/api/users", Access.ADMIN, null),
            new Endpoint(HttpMethod.DELETE, "/api/users/{id}/login-lock", Access.ADMIN, null),
            new Endpoint(HttpMethod.PATCH, "/api/users/{id}/role", Access.ADMIN, ROLE_BODY)
    );

    private static Stream<Endpoint> endpoints(Access... access) {
        Set<Access> wanted = EnumSet.copyOf(Arrays.asList(access));
        return ENDPOINTS.stream().filter(endpoint -> wanted.contains(endpoint.access()));
    }

    static Stream<Endpoint> publicEndpoints() {
        return endpoints(Access.PUBLIC);
    }

    static Stream<Endpoint> nonPublicEndpoints() {
        return endpoints(Access.AGENT, Access.AUTHENTICATED, Access.ADMIN);
    }

    static Stream<Endpoint> agentEndpoints() {
        return endpoints(Access.AGENT);
    }

    static Stream<Endpoint> userEndpoints() {
        return endpoints(Access.AUTHENTICATED, Access.ADMIN);
    }

    static Stream<Endpoint> authenticatedEndpoints() {
        return endpoints(Access.AUTHENTICATED);
    }

    static Stream<Endpoint> adminEndpoints() {
        return endpoints(Access.ADMIN);
    }

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private DeviceRepository deviceRepository;
    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private AlertService alertService;
    @MockitoBean
    private AuthService authService;
    @MockitoBean
    private DeviceService deviceService;
    @MockitoBean
    private DeviceDetailsService deviceDetailsService;
    @MockitoBean
    private MetricService metricService;
    @MockitoBean
    private ThresholdService thresholdService;
    @MockitoBean
    private UserService userService;

    private MockMvc mockMvc;
    private String adminToken;
    private String viewerToken;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        userRepository.deleteAll();
        userRepository.save(User.builder().username(ADMIN_USERNAME).password("unused").role(Role.ADMIN).build());
        userRepository.save(User.builder().username(VIEWER_USERNAME).password("unused").role(Role.VIEWER).build());

        adminToken = jwtService.generateToken(ADMIN_USERNAME, Role.ADMIN.name(), 0);
        viewerToken = jwtService.generateToken(VIEWER_USERNAME, Role.VIEWER.name(), 0);
    }

    private static RequestPostProcessor session(String token) {
        return request -> {
            request.setCookies(new Cookie(AuthCookieService.COOKIE_NAME, token));
            return request;
        };
    }

    private static RequestPostProcessor authorizationHeader(String value) {
        return request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, value);
            return request;
        };
    }

    private ResultActions perform(Endpoint endpoint, RequestPostProcessor credential, String agentKey) throws Exception {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.request(endpoint.method(), endpoint.path());
        if (endpoint.body() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(endpoint.body());
        }
        if (credential != null) {
            builder.with(credential);
        }
        if (endpoint.method() != HttpMethod.GET) {
            builder.with(csrf());
        }
        if (agentKey != null) {
            builder.header(AgentApiKeyFilter.HEADER, agentKey);
        }
        return mockMvc.perform(builder);
    }

    private static void assertAllowed(ResultActions result) throws Exception {
        assertThat(result.andReturn().getResponse().getStatus()).isNotIn(401, 403);
    }

    private static void assertRejected(ResultActions result, int expectedStatus) throws Exception {
        result.andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.status").value(expectedStatus));
    }

    private void assertServicesUntouched() {
        verifyNoInteractions(alertService, authService, deviceService, deviceDetailsService, thresholdService, userService);
        assertThat(mockingDetails(metricService).getInvocations())
                .allSatisfy(invocation -> assertThat(invocation.getMethod().getName()).isEqualTo("checkOfflineDevices"));
    }

    private RequestPostProcessor credentialFor(BadCredential credential) {
        SecretKey foreignKey = Keys.hmacShaKeyFor(FOREIGN_SECRET.getBytes(StandardCharsets.UTF_8));
        SecretKey ownKey = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();

        return switch (credential) {
            case MALFORMED_TOKEN -> session("not.a.jwt");
            case FOREIGN_SECRET_TOKEN -> session(Jwts.builder()
                    .subject(ADMIN_USERNAME)
                    .claim("role", "ADMIN")
                    .issuedAt(new Date(now))
                    .expiration(new Date(now + 3_600_000))
                    .signWith(foreignKey)
                    .compact());
            case EXPIRED_TOKEN -> session(Jwts.builder()
                    .subject(ADMIN_USERNAME)
                    .claim("role", "ADMIN")
                    .issuedAt(new Date(now - 7_200_000))
                    .expiration(new Date(now - 3_600_000))
                    .signWith(ownKey)
                    .compact());
            case UNKNOWN_USER_TOKEN -> session(jwtService.generateToken("ghost-user", "ADMIN", 0));
            case BASIC_SCHEME -> authorizationHeader("Basic c2VjLWFkbWluOnVudXNlZA==");
            case VALID_TOKEN_AS_BEARER_HEADER -> authorizationHeader("Bearer " + adminToken);
        };
    }

    @Test
    void endpointMatrixCoversEveryControllerEndpoint() {
        String controllerPackage = DeviceController.class.getPackageName();
        Set<String> actual = new TreeSet<>();

        handlerMapping.getHandlerMethods().forEach((info, handlerMethod) -> {
            if (handlerMethod.getBeanType().getPackageName().equals(controllerPackage)) {
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                        actual.add(method.name() + " " + pattern);
                    }
                }
            }
        });

        Set<String> expected = ENDPOINTS.stream()
                .map(Endpoint::key)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(actual)
                .as("every controller endpoint must be listed in ENDPOINTS with its expected access level")
                .isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("publicEndpoints")
    void anonymousCanCallPublicEndpoints(Endpoint endpoint) throws Exception {
        assertAllowed(perform(endpoint, null, null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nonPublicEndpoints")
    void anonymousIsRejectedWithJson401(Endpoint endpoint) throws Exception {
        assertRejected(perform(endpoint, null, null), 401);
        assertServicesUntouched();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("authenticatedEndpoints")
    void viewerCanCallReadEndpoints(Endpoint endpoint) throws Exception {
        assertAllowed(perform(endpoint, session(viewerToken), null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("adminEndpoints")
    void viewerIsRejectedWithJson403OnAdminEndpoints(Endpoint endpoint) throws Exception {
        assertRejected(perform(endpoint, session(viewerToken), null), 403);
        assertServicesUntouched();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("userEndpoints")
    void adminCanCallEveryUserEndpoint(Endpoint endpoint) throws Exception {
        assertAllowed(perform(endpoint, session(adminToken), null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("agentEndpoints")
    void agentEndpointsAcceptValidKeyWithoutJwt(Endpoint endpoint) throws Exception {
        assertAllowed(perform(endpoint, null, AGENT_KEY));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("agentEndpoints")
    void agentEndpointsRejectMissingOrWrongKeyEvenWithAdminJwt(Endpoint endpoint) throws Exception {
        assertRejected(perform(endpoint, null, null), 401);
        assertRejected(perform(endpoint, session(adminToken), null), 401);
        assertRejected(perform(endpoint, null, "wrong-key"), 401);
        assertRejected(perform(endpoint, null, AGENT_KEY + "x"), 401);
        assertRejected(perform(endpoint, null, AGENT_KEY.substring(1)), 401);
        assertRejected(perform(endpoint, null, ""), 401);
        assertServicesUntouched();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("userEndpoints")
    void agentKeyDoesNotGrantAccessToUserEndpoints(Endpoint endpoint) throws Exception {
        assertRejected(perform(endpoint, null, AGENT_KEY), 401);
        assertServicesUntouched();
    }

    @ParameterizedTest
    @EnumSource(BadCredential.class)
    void invalidCredentialsAreTreatedAsAnonymous(BadCredential credential) throws Exception {
        RequestPostProcessor badCredential = credentialFor(credential);

        for (Endpoint endpoint : ENDPOINTS) {
            if (endpoint.access() == Access.AUTHENTICATED || endpoint.access() == Access.ADMIN) {
                assertRejected(perform(endpoint, badCredential, null), 401);
            }
        }
        assertServicesUntouched();
    }

    @Test
    void viewerCannotDeleteDevice() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/devices/1")
                        .with(session(viewerToken)).with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(deviceService);
    }

    @Test
    void adminCanDeleteDevice() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/devices/1")
                        .with(session(adminToken)).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    void roleClaimInsideTheTokenIsIgnored() throws Exception {
        String viewerTokenClaimingAdmin = jwtService.generateToken(VIEWER_USERNAME, Role.ADMIN.name(), 0);

        mockMvc.perform(MockMvcRequestBuilders.delete("/api/devices/1")
                        .with(session(viewerTokenClaimingAdmin)).with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(deviceService);
    }

    @Test
    void demotedAdminLosesAccessWithTheSameToken() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/devices/1")
                        .with(session(adminToken)).with(csrf()))
                .andExpect(status().isNoContent());

        User admin = userRepository.findByUsernameIgnoreCase(ADMIN_USERNAME).orElseThrow();
        admin.setRole(Role.VIEWER);
        userRepository.save(admin);

        mockMvc.perform(MockMvcRequestBuilders.delete("/api/devices/1")
                        .with(session(adminToken)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void tokenOfDeletedUserIsRejected() throws Exception {
        userRepository.delete(userRepository.findByUsernameIgnoreCase(ADMIN_USERNAME).orElseThrow());

        mockMvc.perform(MockMvcRequestBuilders.get("/api/devices")
                        .with(session(adminToken)).with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownPathsRequireAuthentication() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/does-not-exist"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/devices/ingest/extra")
                        .contentType(MediaType.APPLICATION_JSON).content(INGEST_BODY))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html"})
    void removedSwaggerPathsAreNotPublic(String path) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get(path))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/swagger-ui.html", "/swagger-ui/index.html"})
    void removedSwaggerPathsDoNotExist(String path) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get(path)
                        .with(session(adminToken)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void viewerGetsDevicesWith200() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/devices")
                        .with(session(viewerToken)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void ingestWithValidAgentKeyReturns201() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/api/devices/ingest")
                        .header(AgentApiKeyFilter.HEADER, AGENT_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(INGEST_BODY))
                .andExpect(status().isCreated());
    }

    @Test
    void detailsWithValidAgentKeyReturns204() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.put("/api/devices/details")
                        .header(AgentApiKeyFilter.HEADER, AGENT_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(DETAILS_BODY))
                .andExpect(status().isNoContent());
    }

    @Test
    void deviceTokenAuthenticatesIngestForItsOwnDeviceOnly() throws Exception {
        Device device = deviceRepository.save(Device.builder()
                .name("token-it-device").type("Linux").location("Unknown").status(DeviceStatus.ONLINE).simulated(false)
                .deviceTokenHash(DeviceTokenService.hash("it-device-token")).build());
        String metric = """
                {"cpu": 10, "ram": 20, "disk": 30}
                """;
        try {
            mockMvc.perform(MockMvcRequestBuilders.post("/api/devices/ingest")
                            .header(DeviceTokenFilter.HEADER, "it-device-token")
                            .contentType(MediaType.APPLICATION_JSON).content(metric))
                    .andExpect(status().isCreated());
            ArgumentCaptor<IngestMetricRequestDTO> captor = ArgumentCaptor.forClass(IngestMetricRequestDTO.class);
            verify(metricService).saveMetric(captor.capture());
            assertThat(captor.getValue().getDeviceId()).isEqualTo(device.getId());

            mockMvc.perform(MockMvcRequestBuilders.post("/api/devices/ingest")
                            .header(DeviceTokenFilter.HEADER, "it-device-token")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"deviceId\": " + (device.getId() + 1) + ", \"cpu\": 10, \"ram\": 20, \"disk\": 30}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("deviceId does not match the device token"));

            assertRejected(mockMvc.perform(MockMvcRequestBuilders.post("/api/devices/ingest")
                    .header(DeviceTokenFilter.HEADER, "wrong-token")
                    .header(AgentApiKeyFilter.HEADER, AGENT_KEY)
                    .contentType(MediaType.APPLICATION_JSON).content(INGEST_BODY)), 401);
        } finally {
            deviceRepository.delete(device);
        }
    }

    @Test
    void deviceTokenDoesNotOpenUserEndpoints() throws Exception {
        assertRejected(mockMvc.perform(MockMvcRequestBuilders.get("/api/devices")
                .header(DeviceTokenFilter.HEADER, "any-token")), 401);
    }
}