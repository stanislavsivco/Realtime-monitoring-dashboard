package com.realtime_monitoring_dashboard.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.security.AuthCookieService;
import com.realtime_monitoring_dashboard.backend.security.JwtService;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "jwt.secret=actuator-health-jwt-secret-that-is-long-enough",
        "agent.api-key=actuator-health-agent-key-that-is-long-enough",
        "admin.password="
})
class ActuatorHealthIntegrationTest {

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private HealthContributorRegistry healthContributors;
    @Autowired
    private Environment environment;

    private MockMvc mockMvc;
    private String adminToken;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        if (userRepository.findByUsernameIgnoreCase("health-admin").isEmpty()) {
            userRepository.save(User.builder().username("health-admin").password("unused").role(Role.ADMIN).build());
        }
        adminToken = jwtService.generateToken("health-admin", Role.ADMIN.name(), 0);
    }

    private RequestPostProcessor admin() {
        return request -> {
            request.setCookies(new Cookie(AuthCookieService.COOKIE_NAME, adminToken));
            return csrf().postProcessRequest(request);
        };
    }

    @Test
    void healthIsPublicAndShowsOnlyTheStatus() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());
    }

    @Test
    void adminDoesNotSeeHealthDetailsEither() throws Exception {
        mockMvc.perform(get("/actuator/health").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void healthIncludesTheDatabaseCheck() {
        assertThat(healthContributors.getContributor("db")).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/env", "/actuator/beans", "/actuator/configprops",
            "/actuator/heapdump", "/actuator/loggers", "/actuator/mappings", "/actuator/health/db"})
    void otherActuatorEndpointsNeedLoginAndDoNotExist(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get(path).with(admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    void shutdownWaitsForRequestsAndScheduledTasks() {
        assertThat(environment.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(environment.getProperty("spring.task.scheduling.shutdown.await-termination", Boolean.class)).isTrue();
        assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("20s");
    }
}
