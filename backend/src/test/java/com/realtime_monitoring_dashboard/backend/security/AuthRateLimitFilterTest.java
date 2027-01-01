package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class AuthRateLimitFilterTest {

    private final SecurityErrorWriter errorWriter = new SecurityErrorWriter(JsonMapper.builder().build());
    private final AuthRateLimitFilter filter = new AuthRateLimitFilter(
            new RateLimiter(2, Duration.ofMinutes(1)),
            new RateLimiter(1, Duration.ofHours(1)),
            errorWriter);

    private static MockHttpServletRequest request(String method, String path, String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(ip);
        return request;
    }

    private static MockFilterChain chainAnswering(int status) {
        return new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest request, HttpServletResponse response) {
                response.setStatus(status);
            }
        });
    }

    private MockHttpServletResponse send(MockHttpServletRequest request, MockFilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private MockHttpServletResponse fail(String method, String path, String ip) throws Exception {
        return send(request(method, path, ip), chainAnswering(401));
    }

    private MockHttpServletResponse succeed(String method, String path, String ip) throws Exception {
        return send(request(method, path, ip), chainAnswering(200));
    }

    @Test
    void loginWithinLimitPassesThrough() throws Exception {
        MockFilterChain chain = chainAnswering(401);

        MockHttpServletResponse response = send(request("POST", "/api/auth/login", "1.1.1.1"), chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void failedLoginsOverLimitReturn429WithRetryAfterAndJsonBody() throws Exception {
        fail("POST", "/api/auth/login", "1.1.1.1");
        fail("POST", "/api/auth/login", "1.1.1.1");
        MockFilterChain chain = chainAnswering(200);

        MockHttpServletResponse response = send(request("POST", "/api/auth/login", "1.1.1.1"), chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString())
                .contains("\"status\":429")
                .contains("Too many attempts")
                .contains("\"path\":\"/api/auth/login\"");
    }

    @Test
    void successfulLoginsDoNotCountTowardsTheLimit() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(succeed("POST", "/api/auth/login", "1.1.1.1").getStatus()).isEqualTo(200);
        }

        fail("POST", "/api/auth/login", "1.1.1.1");
        fail("POST", "/api/auth/login", "1.1.1.1");

        assertThat(fail("POST", "/api/auth/login", "1.1.1.1").getStatus()).isEqualTo(429);
    }

    @Test
    void successfulLoginDoesNotResetEarlierFailures() throws Exception {
        fail("POST", "/api/auth/login", "1.1.1.1");
        succeed("POST", "/api/auth/login", "1.1.1.1");
        fail("POST", "/api/auth/login", "1.1.1.1");

        assertThat(fail("POST", "/api/auth/login", "1.1.1.1").getStatus()).isEqualTo(429);
    }

    @Test
    void successfulRegistrationsStillCount() throws Exception {
        assertThat(succeed("POST", "/api/auth/register", "1.1.1.1").getStatus()).isEqualTo(200);
        assertThat(succeed("POST", "/api/auth/register", "1.1.1.1").getStatus()).isEqualTo(429);
    }

    @Test
    void registerHasItsOwnStricterLimit() throws Exception {
        fail("POST", "/api/auth/login", "1.1.1.1");
        fail("POST", "/api/auth/login", "1.1.1.1");

        assertThat(fail("POST", "/api/auth/register", "1.1.1.1").getStatus()).isEqualTo(401);
        assertThat(fail("POST", "/api/auth/register", "1.1.1.1").getStatus()).isEqualTo(429);
    }

    @Test
    void trailingSlashDoesNotBypassTheLimit() throws Exception {
        fail("POST", "/api/auth/login", "1.1.1.1");
        fail("POST", "/api/auth/login/", "1.1.1.1");

        assertThat(fail("POST", "/api/auth/login//", "1.1.1.1").getStatus()).isEqualTo(429);
    }

    @Test
    void otherAddressIsNotAffected() throws Exception {
        fail("POST", "/api/auth/login", "1.1.1.1");
        fail("POST", "/api/auth/login", "1.1.1.1");

        assertThat(fail("POST", "/api/auth/login", "2.2.2.2").getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPTIONS", "GET"})
    void nonPostRequestsAreNotCounted(String method) throws Exception {
        for (int i = 0; i < 5; i++) {
            fail(method, "/api/auth/login", "1.1.1.1");
        }

        assertThat(fail("POST", "/api/auth/login", "1.1.1.1").getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/devices", "/api/devices/ingest", "/api/users"})
    void otherEndpointsAreNeverLimited(String path) throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(fail("POST", path, "1.1.1.1").getStatus()).isEqualTo(401);
        }
    }

    @Test
    void rotatingAddressesInsideOneIpv6SlashSixtyFourDoesNotBypassTheLimit() throws Exception {
        fail("POST", "/api/auth/login", "2001:db8:1:2::10");
        fail("POST", "/api/auth/login", "2001:db8:1:2::11");

        assertThat(fail("POST", "/api/auth/login", "2001:db8:1:2:aaaa::12").getStatus()).isEqualTo(429);
        assertThat(fail("POST", "/api/auth/login", "2001:db8:1:3::10").getStatus()).isEqualTo(401);
    }

    @Test
    void failedPasswordChangesShareTheLoginLimit() throws Exception {
        fail("PUT", "/api/auth/password", "4.4.4.4");
        fail("PUT", "/api/auth/password", "4.4.4.4");

        assertThat(fail("PUT", "/api/auth/password", "4.4.4.4").getStatus()).isEqualTo(429);
        assertThat(fail("POST", "/api/auth/login", "4.4.4.4").getStatus()).isEqualTo(429);
    }

    @Test
    void successfulPasswordChangesDoNotCount() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(succeed("PUT", "/api/auth/password", "5.5.5.5").getStatus()).isEqualTo(200);
        }

        assertThat(fail("POST", "/api/auth/login", "5.5.5.5").getStatus()).isEqualTo(401);
    }
}
