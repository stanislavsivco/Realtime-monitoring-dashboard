package com.realtime_monitoring_dashboard.backend.exception;

public class RegistrationDisabledException extends RuntimeException {

    public RegistrationDisabledException() {
        super("Public registration is disabled, ask an administrator for an account");
    }
}
