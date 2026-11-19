package com.mindfort.mindfort.service;

/** Safe, value-free outcomes for SMTP readiness and delivery attempts. */
public enum SmtpStatus {
    READY,
    NOT_CONFIGURED,
    AUTH_FAILED,
    TLS_FAILED,
    TIMEOUT,
    CONNECTION_FAILED,
    SENDER_FROM_MISMATCH,
    UNKNOWN_FAILURE
}
