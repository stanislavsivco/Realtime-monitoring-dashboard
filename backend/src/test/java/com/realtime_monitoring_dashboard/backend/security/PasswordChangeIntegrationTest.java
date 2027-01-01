package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.realtime_monitoring_dashboard.backend.repository.UserRepository;
import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "jwt.secret=password-change-jwt-secret-that-is-long-enough",
        "agent.api-key=password-change-agent-key-that-is-long-enough",
        "admin.password=",
        "rate-limit.login-per-minute=3",
        "rate-limit.register-per-hour=1000"
})
class PasswordChangeIntegrationTest {

    private static final String OLD_PASSWORD = "Granite-River-Lamp-42!";
    private static final String NEW_PASSWORD = "Silver-Maple-Cloud-73?";
    private static final AtomicInteger NEXT_IP = new AtomicInteger(1);

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private UserRepository userRepository;

    private MockMvc mockMvc;
    private String clientIp;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        userRepository.deleteAll();
        clientIp = "10.20.0." + NEXT_IP.getAndIncrement();
    }

    private RequestPostProcessor fromClient() {
        return request -> {
            request.setRemoteAddr(clientIp);
            return request;
        };
    }

    private static String credentials(String username, String password) {
        return "{\"username\": \"" + username + "\", \"password\": \"" + password + "\"}";
    }

    private static String passwords(String current, String next) {
        return "{\"currentPassword\": \"" + current + "\", \"newPassword\": \"" + next + "\"}";
    }

    private static Cookie session(String token) {
        return new Cookie(AuthCookieService.COOKIE_NAME, token);
    }

    private static String tokenFrom(ResultActions result) {
        return result.andReturn().getResponse().getCookie(AuthCookieService.COOKIE_NAME).getValue();
    }

    private String register(String username) throws Exception {
        return tokenFrom(mockMvc.perform(post("/api/auth/register").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(credentials(username, OLD_PASSWORD)))
                .andExpect(status().isCreated()));
    }

    private ResultActions login(String username, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login").with(csrf()).with(fromClient())
                .contentType(MediaType.APPLICATION_JSON).content(credentials(username, password)));
    }

    private ResultActions changePassword(String token, String body) throws Exception {
        return mockMvc.perform(put("/api/auth/password").cookie(session(token)).with(csrf()).with(fromClient())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions me(String token) throws Exception {
        return mockMvc.perform(get("/api/auth/me").cookie(session(token)));
    }

    @Test
    void changedPasswordKeepsThisSessionAndRevokesEveryOtherToken() throws Exception {
        String thisBrowser = register("changer");
        String otherBrowser = tokenFrom(login("changer", OLD_PASSWORD).andExpect(status().isOk()));

        ResultActions result = changePassword(thisBrowser, passwords(OLD_PASSWORD, NEW_PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("changer"))
                .andExpect(jsonPath("$.role").value("VIEWER"))
                .andExpect(jsonPath("$.token").doesNotExist());
        String renewed = tokenFrom(result);

        me(renewed).andExpect(status().isOk());
        me(thisBrowser).andExpect(status().isUnauthorized());
        me(otherBrowser).andExpect(status().isUnauthorized());
    }

    @Test
    void onlyTheNewPasswordWorksForLoginAfterTheChange() throws Exception {
        String token = register("relogin");
        changePassword(token, passwords(OLD_PASSWORD, NEW_PASSWORD)).andExpect(status().isOk());

        login("relogin", OLD_PASSWORD).andExpect(status().isUnauthorized());
        login("relogin", NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void wrongCurrentPasswordIsRejectedAndChangesNothing() throws Exception {
        String token = register("wrong.current");

        changePassword(token, passwords("not-my-password", NEW_PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Current password is incorrect"));

        me(token).andExpect(status().isOk());
        login("wrong.current", OLD_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void newPasswordMustDifferFromTheCurrentOne() throws Exception {
        String token = register("same.again");

        changePassword(token, passwords(OLD_PASSWORD, OLD_PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("New password must be different from the current password"));

        me(token).andExpect(status().isOk());
    }

    @Test
    void tooShortNewPasswordFailsValidation() throws Exception {
        String token = register("short.one");

        changePassword(token, passwords(OLD_PASSWORD, "short"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.newPassword").exists());

        login("short.one", OLD_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void newPasswordOverSeventyTwoBytesIsRejectedAndChangesNothing() throws Exception {
        String token = register("long.bytes");

        changePassword(token, passwords(OLD_PASSWORD, "č".repeat(40)))
                .andExpect(status().isBadRequest());

        me(token).andExpect(status().isOk());
        login("long.bytes", OLD_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void changeNeedsCsrfToken() throws Exception {
        String token = register("no.csrf");

        mockMvc.perform(put("/api/auth/password").cookie(session(token))
                        .contentType(MediaType.APPLICATION_JSON).content(passwords(OLD_PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isForbidden());

        login("no.csrf", OLD_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void changeNeedsLogin() throws Exception {
        mockMvc.perform(put("/api/auth/password").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(passwords(OLD_PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void guessingTheCurrentPasswordIsRateLimited() throws Exception {
        String token = register("guessed");

        for (int attempt = 0; attempt < 3; attempt++) {
            changePassword(token, passwords("guess-" + attempt + "-wrong", NEW_PASSWORD))
                    .andExpect(status().isBadRequest());
        }

        changePassword(token, passwords(OLD_PASSWORD, NEW_PASSWORD))
                .andExpect(status().isTooManyRequests());
        assertThat(userRepository.findByUsernameIgnoreCase("guessed").orElseThrow().getTokenVersion()).isZero();
    }

    @Test
    void successfulChangeDoesNotUseUpTheLimit() throws Exception {
        String token = register("many.changes");
        String current = OLD_PASSWORD;

        for (int change = 0; change < 5; change++) {
            String next = "Quiet-Harbor-" + change + "-Bell!";
            token = tokenFrom(changePassword(token, passwords(current, next)).andExpect(status().isOk()));
            current = next;
        }

        assertThat(userRepository.findByUsernameIgnoreCase("many.changes").orElseThrow().getTokenVersion()).isEqualTo(5);
    }
}
