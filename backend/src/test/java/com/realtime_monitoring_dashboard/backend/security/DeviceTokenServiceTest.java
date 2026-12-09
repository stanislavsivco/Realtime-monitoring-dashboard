package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Base64;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.realtime_monitoring_dashboard.backend.repository.DeviceRepository;

class DeviceTokenServiceTest {

    private final DeviceRepository deviceRepository = mock(DeviceRepository.class);
    private final DeviceTokenService service = new DeviceTokenService(deviceRepository);

    @Test
    void newTokenHas32RandomBytesInUrlSafeBase64() {
        String token = service.newToken();

        assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+");
        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
    }

    @Test
    void tokensAreNotRepeated() {
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            tokens.add(service.newToken());
        }

        assertThat(tokens).hasSize(1000);
    }

    @Test
    void hashIsLowercaseSha256Hex() {
        assertThat(DeviceTokenService.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void findDeviceIdLooksUpTheHashNotTheToken() {
        when(deviceRepository.findIdByDeviceTokenHash(DeviceTokenService.hash("abc"))).thenReturn(Optional.of(5L));

        assertThat(service.findDeviceId("abc")).contains(5L);
    }

    @Test
    void blankOrOversizedTokenIsRejectedWithoutDatabaseQuery() {
        assertThat(service.findDeviceId(null)).isEmpty();
        assertThat(service.findDeviceId("  ")).isEmpty();
        assertThat(service.findDeviceId("x".repeat(129))).isEmpty();
        verifyNoInteractions(deviceRepository);
    }
}
