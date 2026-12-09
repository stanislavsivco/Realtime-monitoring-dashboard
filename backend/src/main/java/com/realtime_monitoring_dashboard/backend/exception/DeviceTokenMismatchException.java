package com.realtime_monitoring_dashboard.backend.exception;

public class DeviceTokenMismatchException extends RuntimeException {

    public DeviceTokenMismatchException(String message) {
        super(message);
    }
}
