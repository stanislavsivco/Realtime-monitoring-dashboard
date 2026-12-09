package com.realtime_monitoring_dashboard.backend.security;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import com.realtime_monitoring_dashboard.backend.exception.DeviceTokenMismatchException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class DeviceTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Device-Token";
    public static final String DEVICE_ID_ATTRIBUTE = "authenticatedDeviceId";

    private static final Set<String> PROTECTED_PATHS = Set.of(
            "/api/devices/ingest",
            "/api/devices/details"
    );

    private final DeviceTokenService deviceTokenService;
    private final AgentApiKey agentApiKey;
    private final boolean legacyKeyEnabled;
    private final SecurityErrorWriter errorWriter;

    public DeviceTokenFilter(DeviceTokenService deviceTokenService, String agentApiKey, boolean legacyKeyEnabled,
                             SecurityErrorWriter errorWriter) {
        this.deviceTokenService = deviceTokenService;
        this.agentApiKey = new AgentApiKey(agentApiKey);
        this.legacyKeyEnabled = legacyKeyEnabled;
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        if (!PROTECTED_PATHS.contains(AgentApiKeyFilter.applicationPath(request))) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = request.getHeader(HEADER);
        if (token != null) {
            Optional<Long> deviceId = deviceTokenService.findDeviceId(token);
            if (deviceId.isEmpty()) {
                errorWriter.write(request, response, HttpStatus.UNAUTHORIZED, "Invalid device token");
                return;
            }
            request.setAttribute(DEVICE_ID_ATTRIBUTE, deviceId.get());
            filterChain.doFilter(request, response);
            return;
        }

        if (legacyKeyEnabled && agentApiKey.matches(request.getHeader(AgentApiKeyFilter.HEADER))) {
            filterChain.doFilter(request, response);
            return;
        }

        errorWriter.write(request, response, HttpStatus.UNAUTHORIZED, "Missing or invalid device token");
    }

    public static Long resolveDeviceId(Long tokenDeviceId, Long requestedDeviceId) {
        if (tokenDeviceId == null) {
            if (requestedDeviceId == null) {
                throw new IllegalArgumentException("deviceId is required when no device token is sent");
            }
            return requestedDeviceId;
        }
        if (requestedDeviceId != null && !requestedDeviceId.equals(tokenDeviceId)) {
            throw new DeviceTokenMismatchException("deviceId does not match the device token");
        }
        return tokenDeviceId;
    }
}
