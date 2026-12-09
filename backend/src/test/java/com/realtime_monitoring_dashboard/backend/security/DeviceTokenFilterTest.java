package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.realtime_monitoring_dashboard.backend.exception.DeviceTokenMismatchException;

import tools.jackson.databind.json.JsonMapper;

class DeviceTokenFilterTest {

    private static final String KEY = "agent-key-that-is-at-least-32-bytes-long";
    private static final String TOKEN = "valid-device-token";

    private final SecurityErrorWriter errorWriter = new SecurityErrorWriter(JsonMapper.builder().build());
    private final DeviceTokenService deviceTokenService = mock(DeviceTokenService.class);

    private DeviceTokenFilter filter(boolean legacyKeyEnabled) {
        return new DeviceTokenFilter(deviceTokenService, KEY, legacyKeyEnabled, errorWriter);
    }

    private MockHttpServletResponse run(DeviceTokenFilter filter, MockHttpServletRequest request, MockFilterChain chain)
            throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/devices/ingest", "/api/devices/details"})
    void validTokenPassesAndTellsTheControllerWhichDeviceItIs(String path) throws Exception {
        when(deviceTokenService.findDeviceId(TOKEN)).thenReturn(Optional.of(5L));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.addHeader(DeviceTokenFilter.HEADER, TOKEN);
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = run(filter(false), request, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
        assertThat(request.getAttribute(DeviceTokenFilter.DEVICE_ID_ATTRIBUTE)).isEqualTo(5L);
    }

    @Test
    void unknownTokenReturns401EvenWithValidAgentKey() throws Exception {
        when(deviceTokenService.findDeviceId("stolen-or-reset")).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/devices/ingest");
        request.addHeader(DeviceTokenFilter.HEADER, "stolen-or-reset");
        request.addHeader(AgentApiKeyFilter.HEADER, KEY);
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = run(filter(true), request, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"message\":\"Invalid device token\"");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void agentKeyAloneWorksWhileLegacyModeIsOn() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/devices/ingest");
        request.addHeader(AgentApiKeyFilter.HEADER, KEY);
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = run(filter(true), request, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
        assertThat(request.getAttribute(DeviceTokenFilter.DEVICE_ID_ATTRIBUTE)).isNull();
        verifyNoInteractions(deviceTokenService);
    }

    @Test
    void agentKeyAloneIsRejectedWhenLegacyModeIsOff() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/devices/ingest");
        request.addHeader(AgentApiKeyFilter.HEADER, KEY);
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = run(filter(false), request, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"message\":\"Missing or invalid device token\"");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void wrongOrMissingAgentKeyIsRejectedInLegacyMode() throws Exception {
        MockHttpServletRequest wrong = new MockHttpServletRequest("PUT", "/api/devices/details");
        wrong.addHeader(AgentApiKeyFilter.HEADER, KEY + "x");
        assertThat(run(filter(true), wrong, new MockFilterChain()).getStatus()).isEqualTo(401);

        MockHttpServletRequest missing = new MockHttpServletRequest("PUT", "/api/devices/details");
        assertThat(run(filter(true), missing, new MockFilterChain()).getStatus()).isEqualTo(401);
    }

    @Test
    void trailingSlashIsStillProtected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/devices/ingest/");
        MockFilterChain chain = new MockFilterChain();

        assertThat(run(filter(true), request, chain).getStatus()).isEqualTo(401);
        assertThat(chain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/devices", "/api/devices/register", "/api/devices/1/details", "/api/alerts"})
    void otherPathsAreNotChecked(String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        MockFilterChain chain = new MockFilterChain();

        run(filter(false), request, chain);

        assertThat(chain.getRequest()).isNotNull();
        verifyNoInteractions(deviceTokenService);
    }

    @Test
    void tokenDecidesTheDeviceWhenBodyHasNoDeviceId() {
        assertThat(DeviceTokenFilter.resolveDeviceId(5L, null)).isEqualTo(5L);
    }

    @Test
    void sameDeviceIdInBodyIsAccepted() {
        assertThat(DeviceTokenFilter.resolveDeviceId(5L, 5L)).isEqualTo(5L);
    }

    @Test
    void otherDeviceIdInBodyIsRejected() {
        assertThatThrownBy(() -> DeviceTokenFilter.resolveDeviceId(5L, 7L))
                .isInstanceOf(DeviceTokenMismatchException.class)
                .hasMessage("deviceId does not match the device token");
    }

    @Test
    void legacyRequestUsesDeviceIdFromBody() {
        assertThat(DeviceTokenFilter.resolveDeviceId(null, 7L)).isEqualTo(7L);
    }

    @Test
    void legacyRequestWithoutDeviceIdIsRejected() {
        assertThatThrownBy(() -> DeviceTokenFilter.resolveDeviceId(null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("deviceId is required when no device token is sent");
    }
}
