package com.realtime_monitoring_dashboard.backend.security;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

@Component
public class AuthCookieService {

    public static final String COOKIE_NAME = "access_token";

    private static final List<String> SAME_SITE_VALUES = List.of("Strict", "Lax", "None");

    private final String sameSite;
    private final boolean secure;
    private final Duration maxAge;

    public AuthCookieService(@Value("${auth.cookie.same-site}") String sameSite,
                             @Value("${auth.cookie.secure}") boolean secure,
                             @Value("${jwt.expiration-ms}") long expirationMs) {
        this.sameSite = normalizeSameSite(sameSite);
        if ("None".equals(this.sameSite) && !secure) {
            throw new IllegalStateException("AUTH_COOKIE_SAME_SITE=None requires AUTH_COOKIE_SECURE=true");
        }
        this.secure = secure;
        this.maxAge = Duration.ofMillis(expirationMs);
    }

    public ResponseCookie create(String token) {
        return builder(token).maxAge(maxAge).build();
    }

    public ResponseCookie clear() {
        return builder("").maxAge(Duration.ZERO).build();
    }

    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }

        return Arrays.stream(cookies)
                .filter(cookie -> COOKIE_NAME.equals(cookie.getName()))
                .map(Cookie::getValue)
                .filter(value -> value != null && !value.isBlank())
                .findFirst();
    }

    public void applyAttributes(ResponseCookie.ResponseCookieBuilder builder) {
        builder.secure(secure).sameSite(sameSite);
    }

    private ResponseCookie.ResponseCookieBuilder builder(String value) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .path("/");
        applyAttributes(builder);
        return builder;
    }

    static String normalizeSameSite(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("AUTH_COOKIE_SAME_SITE must be one of " + SAME_SITE_VALUES);
        }

        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        String normalized = Character.toUpperCase(trimmed.charAt(0)) + trimmed.substring(1);

        if (!SAME_SITE_VALUES.contains(normalized)) {
            throw new IllegalStateException("AUTH_COOKIE_SAME_SITE must be one of " + SAME_SITE_VALUES + ", got: " + raw);
        }
        return normalized;
    }
}
