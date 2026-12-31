package com.realtime_monitoring_dashboard.backend.exception;

import lombok.Getter;

@Getter
public class WeakPasswordException extends RuntimeException {

    private final String field;

    public WeakPasswordException(String field, String message) {
        super(message);
        this.field = field;
    }
}
