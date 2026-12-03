package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.web.MockHttpServletRequest;

import jakarta.servlet.http.Cookie;

class AuthCookieServiceTest {

    private final AuthCookieService service = new AuthCookieService("Lax", true, 3_600_000);

    @Test
    void createdCookieIsHttpOnlySecureAndLivesAsLongAsTheToken() {
        ResponseCookie cookie = service.create("jwt-token");

        assertThat(cookie.getName()).isEqualTo(AuthCookieService.COOKIE_NAME);
        assertThat(cookie.getValue()).isEqualTo("jwt-token");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Lax");
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofHours(1));
        assertThat(cookie.getDomain()).isNull();
    }

    @Test
    void clearedCookieIsEmptyAndExpiresImmediately() {
        ResponseCookie cookie = service.clear();

        assertThat(cookie.getName()).isEqualTo(AuthCookieService.COOKIE_NAME);
        assertThat(cookie.getValue()).isEmpty();
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/");
    }

    @Test
    void sameSiteNoneWithSecureIsAccepted() {
        ResponseCookie cookie = new AuthCookieService("None", true, 60_000).create("t");

        assertThat(cookie.getSameSite()).isEqualTo("None");
        assertThat(cookie.isSecure()).isTrue();
    }

    @Test
    void sameSiteNoneWithoutSecureFailsAtStartup() {
        assertThatThrownBy(() -> new AuthCookieService("None", false, 60_000))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AUTH_COOKIE_SECURE=true");
    }

    @Test
    void insecureCookieIsAllowedForLax() {
        assertThat(new AuthCookieService("Lax", false, 60_000).create("t").isSecure()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"lax, Lax", "STRICT, Strict", " none , None", "Lax, Lax"})
    void sameSiteIsNormalized(String raw, String expected) {
        assertThat(AuthCookieService.normalizeSameSite(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "Relaxed", "no"})
    void unknownSameSiteFailsAtStartup(String raw) {
        assertThatThrownBy(() -> new AuthCookieService(raw, true, 60_000))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AUTH_COOKIE_SAME_SITE");
    }

    @Test
    void missingSameSiteFailsAtStartup() {
        assertThatThrownBy(() -> new AuthCookieService(null, true, 60_000))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void readReturnsTokenFromAuthCookie() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("other", "x"), new Cookie(AuthCookieService.COOKIE_NAME, "jwt-token"));

        assertThat(service.read(request)).contains("jwt-token");
    }

    @Test
    void readReturnsEmptyWithoutCookies() {
        assertThat(service.read(new MockHttpServletRequest())).isEmpty();
    }

    @Test
    void readIgnoresBlankAuthCookie() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthCookieService.COOKIE_NAME, ""));

        assertThat(service.read(request)).isEmpty();
    }

    @Test
    void applyAttributesCopiesSecureAndSameSiteToOtherCookies() {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from("XSRF-TOKEN", "abc");
        new AuthCookieService("None", true, 60_000).applyAttributes(builder);

        ResponseCookie cookie = builder.build();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("None");
    }
}
