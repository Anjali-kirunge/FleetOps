package com.fleetops.exception;

public class BackpressureException extends RuntimeException {
    private final int retryAfterSeconds;

    public BackpressureException(String message, int retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
