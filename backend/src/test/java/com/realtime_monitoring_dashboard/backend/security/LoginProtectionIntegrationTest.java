package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.realtime_monitoring_dashboard.backend.model.Role;
import com.realtime_monitoring_dashboard.backend.model.User;
import com.realtime_monitoring_dashboard.backend.repository.LoginAttemptRepository;
import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.service.LoginThrottleService;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "jwt.secret=login-protection-jwt-secret-that-is-long-enough",
        "agent.api-key=login-protection-agent-key-that-is-long-enough",
        "admin.password=",
        "rate-limit.login-per-minute=1000",
        "rate-limit.register-per-hour=1000"
})
class LoginProtectionIntegrationTest {

    private static final String PASSWORD = "Granite-River-Lamp-42!";
    private static final AtomicInteger NEXT_IP = new AtomicInteger(1);

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private LoginAttemptRepository loginAttemptRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private LoginThrottleService loginThrottleService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        loginAttemptRepository.deleteAll();
        userRepository.deleteAll();
    }

    private User saveUser(String username, Role role) {
        return userRepository.save(User.builder().username(username).password(passwordEncoder.encode(PASSWORD)).role(role).build());
    }

    private static RequestPostProcessor newAddress() {
        String ip = "198.51.100." + NEXT_IP.getAndIncrement() % 250;
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private ResultActions login(String username, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login").with(csrf()).with(newAddress())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\": \"" + username + "\", \"password\": \"" + password + "\"}"));
    }

    private void failLogins(String username, int count) throws Exception {
        for (int i = 0; i < count; i++) {
            login(username, "Wrong-Guess-" + i + "!").andExpect(status().isUnauthorized());
        }
    }

    private void expireLock(String username) {
        jdbcTemplate.update("update login_attempts set locked_until = now() - interval '1 second' where username_key = ?",
                LoginThrottleService.key(username));
    }

    @Test
    void fiveWrongPasswordsLockTheAccountEvenFromDifferentAddresses() throws Exception {
        saveUser("victim", Role.VIEWER);
        failLogins("victim", 5);

        login("victim", "Wrong-Guess-6!")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", matchesPattern("5[5-9]|60")))
                .andExpect(jsonPath("$.message").value(startsWith("Too many failed attempts for this account, try again in ")));
    }

    @Test
    void lockedAccountRejectsEvenTheCorrectPassword() throws Exception {
        saveUser("victim", Role.VIEWER);
        failLogins("victim", 5);

        login("victim", PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void unknownUsernameBehavesExactlyLikeAnExistingOne() throws Exception {
        failLogins("nobody-here", 5);

        login("nobody-here", "Wrong-Guess-6!").andExpect(status().isTooManyRequests());
    }

    @Test
    void successfulLoginResetsTheCounter() throws Exception {
        saveUser("forgetful", Role.VIEWER);
        failLogins("forgetful", 4);
        login("forgetful", PASSWORD).andExpect(status().isOk());

        failLogins("forgetful", 4);
        login("forgetful", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void usernameCaseDoesNotCreateASeparateCounter() throws Exception {
        saveUser("victim", Role.VIEWER);
        failLogins("victim", 3);
        failLogins("VICTIM", 2);

        login("Victim", PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void afterTheLockEndsTheCorrectPasswordWorksAndClearsTheHistory() throws Exception {
        saveUser("victim", Role.VIEWER);
        failLogins("victim", 5);
        expireLock("victim");

        login("victim", PASSWORD).andExpect(status().isOk());
        assertThat(loginAttemptRepository.count()).isZero();
    }

    @Test
    void anotherWrongPasswordAfterTheLockGivesALongerLock() throws Exception {
        saveUser("victim", Role.VIEWER);
        failLogins("victim", 5);
        expireLock("victim");
        failLogins("victim", 1);

        login("victim", "Wrong-Guess-7!")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", matchesPattern("29[5-9]|300")));
    }

    @Test
    void lockedAttemptsDoNotMakeTheLockLonger() throws Exception {
        saveUser("victim", Role.VIEWER);
        failLogins("victim", 5);
        for (int i = 0; i < 10; i++) {
            login("victim", "Wrong-Guess-" + i + "!").andExpect(status().isTooManyRequests());
        }
        expireLock("victim");
        failLogins("victim", 1);

        login("victim", "Wrong-Guess-8!").andExpect(header().string("Retry-After", matchesPattern("29[5-9]|300")));
    }

    @Test
    void adminCanUnlockAnAccount() throws Exception {
        saveUser("boss", Role.ADMIN);
        User victim = saveUser("victim", Role.VIEWER);
        failLogins("victim", 5);
        Cookie admin = new Cookie(AuthCookieService.COOKIE_NAME, jwtService.generateToken("boss", Role.ADMIN.name(), 0));

        mockMvc.perform(delete("/api/users/" + victim.getId() + "/login-lock").cookie(admin).with(csrf()))
                .andExpect(status().isNoContent());

        login("victim", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void wrongCurrentPasswordOnChangeCountsTowardsTheLock() throws Exception {
        saveUser("victim", Role.VIEWER);
        Cookie session = new Cookie(AuthCookieService.COOKIE_NAME, jwtService.generateToken("victim", Role.VIEWER.name(), 0));
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(put("/api/auth/password").cookie(session).with(csrf()).with(newAddress())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"currentPassword\": \"Wrong-Guess-" + i + "!\", \"newPassword\": \"Silver-Maple-Cloud-73?\"}"))
                    .andExpect(status().isBadRequest());
        }

        login("victim", PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void weakNewPasswordAfterTheRightCurrentOneIsNotCountedAsAFailure() throws Exception {
        saveUser("victim", Role.VIEWER);
        Cookie session = new Cookie(AuthCookieService.COOKIE_NAME, jwtService.generateToken("victim", Role.VIEWER.name(), 0));
        for (int i = 0; i < 6; i++) {
            mockMvc.perform(put("/api/auth/password").cookie(session).with(csrf()).with(newAddress())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"currentPassword\": \"" + PASSWORD + "\", \"newPassword\": \"password\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors.newPassword").exists());
        }

        login("victim", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void registrationRejectsAWeakPasswordWithTheReasons() throws Exception {
        mockMvc.perform(post("/api/auth/register").with(csrf()).with(newAddress())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\": \"newcomer\", \"password\": \"Password123!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.password").value("Password is too weak: do not use a common or leaked password"));

        assertThat(userRepository.findByUsernameIgnoreCase("newcomer")).isEmpty();
    }

    @Test
    void forgettingRemovesOnlyOldUnlockedEntries() throws Exception {
        failLogins("old-entry", 2);
        failLogins("fresh-entry", 2);
        failLogins("locked-entry", 5);
        jdbcTemplate.update("update login_attempts set last_failure_at = now() - interval '2 days' where username_key in (?, ?)",
                LoginThrottleService.key("old-entry"), LoginThrottleService.key("locked-entry"));
        jdbcTemplate.update("update login_attempts set locked_until = now() + interval '1 hour' where username_key = ?",
                LoginThrottleService.key("locked-entry"));

        loginThrottleService.forgetOldFailures();

        assertThat(loginAttemptRepository.findAll()).extracting("usernameKey")
                .containsExactlyInAnyOrder(LoginThrottleService.key("fresh-entry"), LoginThrottleService.key("locked-entry"));
    }
}
