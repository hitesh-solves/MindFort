package com.mindfort.mindfort.service;

import jakarta.annotation.PostConstruct;
import jakarta.mail.Transport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Startup/readiness SMTP check. It only opens an authenticated transport session;
 * it never sends a message and never records configuration values.
 */
@Service
public class SmtpDiagnosticService {

    private static final Logger log = LoggerFactory.getLogger(SmtpDiagnosticService.class);
    private static final int MAX_ERROR_CLASS_LENGTH = 120;

    private final SmtpConfiguration configuration;
    private final JavaMailSenderHolder mailSenderHolder;

    private volatile Report report;

    public SmtpDiagnosticService(
            SmtpConfiguration configuration,
            @Autowired(required = false) org.springframework.mail.javamail.JavaMailSender mailSender
    ) {
        this.configuration = configuration;
        this.mailSenderHolder = new JavaMailSenderHolder(mailSender);
    }

    @PostConstruct
    public void initialize() {
        this.report = new Report(
                SmtpStatus.NOT_CONFIGURED,
                Instant.now(),
                configuration.missingVariables(),
                SmtpStatus.NOT_CONFIGURED,
                Instant.now(),
                null,
                null
        );
    }

    public synchronized Report refresh() {
        List<String> missing = configuration.missingVariables();
        if (!configuration.isConfigured()) {
            report = new Report(
                    SmtpStatus.NOT_CONFIGURED,
                    Instant.now(),
                    missing,
                    report == null ? SmtpStatus.NOT_CONFIGURED : report.lastDeliveryStatus(),
                    report == null ? Instant.now() : report.lastDeliveryAt(),
                    null,
                    report == null ? null : report.lastDeliveryErrorClass()
            );
            log.warn("[MindFort Mail] SMTP readiness: NOT_CONFIGURED; missing variables: {}",
                    String.join(", ", missing));
            return report;
        }

        Transport transport = null;
        try {
            transport = mailSenderHolder.getTransport();
            transport.connect(
                    configuration.getHost(),
                    configuration.getPort(),
                    configuration.getUsername(),
                    configuration.getPassword()
            );
            report = new Report(
                    SmtpStatus.READY,
                    Instant.now(),
                    List.of(),
                    report == null ? SmtpStatus.READY : report.lastDeliveryStatus(),
                    report == null ? Instant.now() : report.lastDeliveryAt(),
                    null,
                    report == null ? null : report.lastDeliveryErrorClass()
            );
            log.info("[MindFort Mail] SMTP readiness: READY");
        } catch (Exception ex) {
            SmtpStatus status = SmtpFailureClassifier.classify(ex);
            report = new Report(
                    status,
                    Instant.now(),
                    List.of(),
                    report == null ? status : report.lastDeliveryStatus(),
                    report == null ? Instant.now() : report.lastDeliveryAt(),
                    safeErrorClass(ex),
                    report == null ? null : report.lastDeliveryErrorClass()
            );
            log.warn("[MindFort Mail] SMTP readiness: {} ({})", status, safeErrorClass(ex));
        } finally {
            if (transport != null) {
                try {
                    transport.close();
                } catch (Exception ignored) {
                    // Closing a failed transport is best-effort; no value-bearing diagnostics are emitted.
                }
            }
        }
        return report;
    }

    public Report current() {
        Report snapshot = report;
        return snapshot == null ? initializeAndGet() : snapshot;
    }

    public void recordDelivery(SmtpStatus status) {
        recordDelivery(status, null);
    }

    public void recordDelivery(SmtpStatus status, Exception exception) {
        synchronized (this) {
            Report previous = current();
            report = new Report(
                    previous.status(),
                    previous.checkedAt(),
                    previous.missingVariables(),
                    status,
                    Instant.now(),
                    previous.lastErrorClass(),
                    exception == null ? null : safeErrorClass(exception)
            );
        }
    }

    public boolean isReady() {
        return current().status() == SmtpStatus.READY;
    }

    private Report initializeAndGet() {
        initialize();
        return report;
    }

    private static String safeErrorClass(Exception exception) {
        java.util.ArrayDeque<Throwable> pending = new java.util.ArrayDeque<>();
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        pending.add(exception);
        Throwable deepest = exception;
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 32) {
            Throwable current = pending.removeFirst();
            if (!seen.add(current)) continue;
            deepest = current;
            if (current.getCause() != null) pending.addLast(current.getCause());
            if (current instanceof jakarta.mail.MessagingException mailException
                    && mailException.getNextException() != null) {
                pending.addLast(mailException.getNextException());
            }
            for (Throwable suppressed : current.getSuppressed()) pending.addLast(suppressed);
        }
        String name = deepest.getClass().getSimpleName();
        return name.length() > MAX_ERROR_CLASS_LENGTH
                ? name.substring(0, MAX_ERROR_CLASS_LENGTH)
                : name;
    }

    /** Holds the optional mail sender without exposing it through public API. */
    private static final class JavaMailSenderHolder {
        private final org.springframework.mail.javamail.JavaMailSenderImpl mailSender;

        private JavaMailSenderHolder(org.springframework.mail.javamail.JavaMailSender mailSender) {
            this.mailSender = mailSender instanceof org.springframework.mail.javamail.JavaMailSenderImpl impl
                    ? impl
                    : null;
        }

        private org.springframework.mail.javamail.JavaMailSenderImpl get() {
            if (mailSender == null) {
                throw new IllegalStateException("JavaMailSender is unavailable.");
            }
            return mailSender;
        }

        private Transport getTransport() throws jakarta.mail.MessagingException {
            return get().getSession().getTransport();
        }
    }

    /** Value-free diagnostic snapshot safe for an authenticated API response. */
    public record Report(
            SmtpStatus status,
            Instant checkedAt,
            List<String> missingVariables,
            SmtpStatus lastDeliveryStatus,
            Instant lastDeliveryAt,
            String lastErrorClass,
            String lastDeliveryErrorClass
    ) {
        public Report {
            missingVariables = missingVariables == null ? List.of() : List.copyOf(missingVariables);
        }
    }
}
