package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.WebSocketHandler;

import jakarta.servlet.http.Cookie;

class AuthCookieHandshakeInterceptorTest {

    private final AuthCookieHandshakeInterceptor interceptor =
            new AuthCookieHandshakeInterceptor(new AuthCookieService("Lax", true, 60_000));
    private final WebSocketHandler handler = mock(WebSocketHandler.class);
    private final ServletServerHttpResponse response = new ServletServerHttpResponse(new MockHttpServletResponse());

    @Test
    void storesTokenFromAuthCookieInSessionAttributes() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        servletRequest.setCookies(new Cookie(AuthCookieService.COOKIE_NAME, "jwt-token"));
        Map<String, Object> attributes = new HashMap<>();

        boolean proceed = interceptor.beforeHandshake(new ServletServerHttpRequest(servletRequest), response, handler, attributes);

        assertThat(proceed).isTrue();
        assertThat(attributes).containsEntry(AuthCookieHandshakeInterceptor.TOKEN_ATTRIBUTE, "jwt-token");
    }

    @Test
    void handshakeWithoutCookieContinuesWithoutToken() {
        Map<String, Object> attributes = new HashMap<>();

        boolean proceed = interceptor.beforeHandshake(
                new ServletServerHttpRequest(new MockHttpServletRequest()), response, handler, attributes);

        assertThat(proceed).isTrue();
        assertThat(attributes).isEmpty();
    }

    @Test
    void nonServletRequestIsIgnored() {
        Map<String, Object> attributes = new HashMap<>();

        boolean proceed = interceptor.beforeHandshake(mock(ServerHttpRequest.class), response, handler, attributes);

        assertThat(proceed).isTrue();
        assertThat(attributes).isEmpty();
    }
}
