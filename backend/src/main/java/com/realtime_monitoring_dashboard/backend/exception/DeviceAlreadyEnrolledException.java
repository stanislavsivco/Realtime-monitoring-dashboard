package com.realtime_monitoring_dashboard.backend.exception;

public class DeviceAlreadyEnrolledException extends RuntimeException {

    public DeviceAlreadyEnrolledException(String message) {
        super(message);
    }
}
