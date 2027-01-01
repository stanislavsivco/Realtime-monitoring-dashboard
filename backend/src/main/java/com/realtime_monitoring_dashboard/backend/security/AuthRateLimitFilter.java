package com.realtime_monitoring_dashboard.backend.security;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class AuthRateLimitFilter extends OncePerRequestFilter {

    static final String LOGIN_PATH = "/api/auth/login";
    static final String REGISTER_PATH = "/api/auth/register";
    static final String PASSWORD_PATH = "/api/auth/password";

    private static final Set<String> SUCCESS_IS_FREE = Set.of(LOGIN_PATH, PASSWORD_PATH);
    private static final Set<String> LIMITED_METHODS = Set.of(HttpMethod.POST.name(), HttpMethod.PUT.name());

    private final Map<String, RateLimiter> limiters;
    private final SecurityErrorWriter errorWriter;

    public AuthRateLimitFilter(RateLimiter loginLimiter, RateLimiter registerLimiter, SecurityErrorWriter errorWriter) {
        this.limiters = Map.of(LOGIN_PATH, loginLimiter, REGISTER_PATH, registerLimiter, PASSWORD_PATH, loginLimiter);
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String path = AgentApiKeyFilter.applicationPath(request);
        RateLimiter limiter = limiters.get(path);
        if (limiter == null || !LIMITED_METHODS.contains(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = limiter.tryAcquire(ClientAddress.limitKey(request.getRemoteAddr()));
        if (retryAfterSeconds > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
            errorWriter.write(request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "Too many attempts, try again in " + retryAfterSeconds + " seconds");
            return;
        }

        filterChain.doFilter(request, response);

        if (SUCCESS_IS_FREE.contains(path) && isSuccess(response.getStatus())) {
            limiter.release(ClientAddress.limitKey(request.getRemoteAddr()));
        }
    }

    private static boolean isSuccess(int status) {
        return status >= 200 && status < 300;
    }
}
