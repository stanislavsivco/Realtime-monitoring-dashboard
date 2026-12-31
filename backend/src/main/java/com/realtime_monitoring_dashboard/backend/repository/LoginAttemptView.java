package com.realtime_monitoring_dashboard.backend.repository;

import java.time.LocalDateTime;

public interface LoginAttemptView {

    Integer getFailedCount();

    LocalDateTime getLockedUntil();
}
