package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.realtime_monitoring_dashboard.backend.support.PostgresTestDatabase;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "jwt.secret=forwarded-for-jwt-secret-that-is-long-enough",
        "agent.api-key=forwarded-for-agent-key-that-is-long-enough",
        "admin.password=",
        "rate-limit.login-per-minute=3",
        "rate-limit.register-per-hour=1000"
})
class ForwardedForIntegrationTest {

    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern XSRF_COOKIE = Pattern.compile("XSRF-TOKEN=([^;]+)");
    private static final AtomicInteger NEXT_USER = new AtomicInteger();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private String csrfCookie;
    private String csrfToken;

    @BeforeEach
    void fetchCsrfToken() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(url("/api/auth/csrf")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        Matcher token = TOKEN.matcher(response.body());
        Matcher cookie = XSRF_COOKIE.matcher(String.join(";", response.headers().allValues("set-cookie")));
        assertThat(token.find()).isTrue();
        assertThat(cookie.find()).isTrue();
        csrfToken = token.group(1);
        csrfCookie = cookie.group(1);
    }

    private URI url(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private int failedLogin(String forwardedFor) throws Exception {
        String body = "{\"username\": \"xff-user-" + NEXT_USER.incrementAndGet() + "\", \"password\": \"Wrong-Guess-1!\"}";
        HttpRequest request = HttpRequest.newBuilder(url("/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("Cookie", "XSRF-TOKEN=" + csrfCookie)
                .header("X-XSRF-TOKEN", csrfToken)
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void rotatingAFakeAddressInFrontOfTheProxyEntryDoesNotBypassTheLimit() throws Exception {
        for (int i = 1; i <= 3; i++) {
            assertThat(failedLogin("10.9.9." + i + ", 203.0.113.7")).isEqualTo(401);
        }

        assertThat(failedLogin("10.9.9.4, 203.0.113.7")).isEqualTo(429);
        assertThat(failedLogin("8.8.8.8, 1.1.1.1, 203.0.113.7")).isEqualTo(429);
    }

    @Test
    void anotherRealClientBehindTheProxyHasItsOwnLimit() throws Exception {
        for (int i = 1; i <= 3; i++) {
            assertThat(failedLogin("203.0.113.20")).isEqualTo(401);
        }

        assertThat(failedLogin("203.0.113.20")).isEqualTo(429);
        assertThat(failedLogin("203.0.113.21")).isEqualTo(401);
    }
}
