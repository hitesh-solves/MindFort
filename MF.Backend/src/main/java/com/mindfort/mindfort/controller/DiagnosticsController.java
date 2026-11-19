package com.mindfort.mindfort.controller;

import com.mindfort.mindfort.service.SmtpDiagnosticService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated, value-free operational diagnostics. */
@RestController
@RequestMapping("/api/diagnostics")
public class DiagnosticsController {

    private final SmtpDiagnosticService smtpDiagnosticService;

    public DiagnosticsController(SmtpDiagnosticService smtpDiagnosticService) {
        this.smtpDiagnosticService = smtpDiagnosticService;
    }

    @GetMapping("/smtp")
    public SmtpDiagnosticService.Report smtpStatus() {
        return smtpDiagnosticService.current();
    }

    @PostMapping("/smtp/refresh")
    public SmtpDiagnosticService.Report refreshSmtp() {
        return smtpDiagnosticService.refresh();
    }
}
