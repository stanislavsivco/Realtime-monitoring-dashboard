package com.realtime_monitoring_dashboard.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

class ClientAddressTest {

    @Test
    void ipv4AddressIsItsOwnKey() {
        assertThat(ClientAddress.limitKey("203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(ClientAddress.limitKey("203.0.113.8")).isNotEqualTo(ClientAddress.limitKey("203.0.113.7"));
    }

    @Test
    void addressesFromTheSameIpv6SlashSixtyFourShareOneKey() {
        String first = ClientAddress.limitKey("2001:db8:abcd:12::1");
        String second = ClientAddress.limitKey("2001:db8:abcd:12:ffff:ffff:ffff:ffff");
        String full = ClientAddress.limitKey("2001:0db8:abcd:0012:0000:0000:0000:0042");

        assertThat(first).isEqualTo(second).isEqualTo(full).isEqualTo("20010db8abcd0012::/64");
    }

    @Test
    void differentIpv6SlashSixtyFourGetsAnotherKey() {
        assertThat(ClientAddress.limitKey("2001:db8:abcd:13::1")).isNotEqualTo(ClientAddress.limitKey("2001:db8:abcd:12::1"));
    }

    @Test
    void ipv4MappedIpv6IsTreatedAsIpv4() {
        assertThat(ClientAddress.limitKey("::ffff:203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @Test
    void loopbackIpv6HasAStableKey() {
        assertThat(ClientAddress.limitKey("0:0:0:0:0:0:0:1")).isEqualTo(ClientAddress.limitKey("::1"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void missingAddressFallsBackToOneSharedKey(String address) {
        assertThat(ClientAddress.limitKey(address)).isEqualTo("unknown");
    }

    @Test
    void invalidAddressIsUsedAsIsWithoutLookingItUp() {
        assertThat(ClientAddress.limitKey("not:an:address:zz")).isEqualTo("not:an:address:zz");
    }
}
