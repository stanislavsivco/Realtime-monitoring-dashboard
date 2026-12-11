package com.realtime_monitoring_dashboard.backend.service;

import com.realtime_monitoring_dashboard.backend.dto.AuthResponseDTO;

public record AuthSession(String token, AuthResponseDTO user) {

    @Override
    public String toString() {
        return "AuthSession[user=" + user + "]";
    }
}
