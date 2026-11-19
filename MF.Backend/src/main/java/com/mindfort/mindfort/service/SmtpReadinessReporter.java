package com.mindfort.mindfort.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Runs the non-sending SMTP readiness check after the application context is ready. */
@Component
public class SmtpReadinessReporter implements ApplicationRunner {

    private final SmtpDiagnosticService diagnosticService;

    @Value("${mindfort.smtp.readiness.enabled:true}")
    private boolean enabled;

    public SmtpReadinessReporter(SmtpDiagnosticService diagnosticService) {
        this.diagnosticService = diagnosticService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (enabled) {
            diagnosticService.refresh();
        }
    }
}
