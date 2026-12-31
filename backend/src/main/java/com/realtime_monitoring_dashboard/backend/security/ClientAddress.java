package com.realtime_monitoring_dashboard.backend.security;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HexFormat;

public final class ClientAddress {

    static final int IPV6_PREFIX_BYTES = 8;

    private ClientAddress() {
    }

    public static String limitKey(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return "unknown";
        }
        String address = remoteAddr.trim();
        if (address.indexOf(':') < 0) {
            return address;
        }
        try {
            InetAddress parsed = InetAddress.getByName(address);
            if (parsed instanceof Inet6Address) {
                return HexFormat.of().formatHex(parsed.getAddress(), 0, IPV6_PREFIX_BYTES) + "::/64";
            }
            return parsed.getHostAddress();
        } catch (UnknownHostException ex) {
            return address;
        }
    }
}
