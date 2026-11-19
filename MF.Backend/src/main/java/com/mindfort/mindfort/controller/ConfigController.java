package com.mindfort.mindfort.controller;

import com.mindfort.mindfort.service.ExternalListService;
import com.mindfort.mindfort.service.GeminiService;
import com.mindfort.mindfort.service.SmtpDiagnosticService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Unified, value-free configuration status for the dashboard. Reports only
 * configured/missing/ready states — never secret values.
 */
@RestController
@RequestMapping("/api/config")
public class ConfigController {

    private final SmtpDiagnosticService smtpDiagnosticService;
    private final GeminiService geminiService;
    private final ExternalListService externalListService;

    public ConfigController(
            SmtpDiagnosticService smtpDiagnosticService,
            GeminiService geminiService,
            ExternalListService externalListService
    ) {
        this.smtpDiagnosticService = smtpDiagnosticService;
        this.geminiService = geminiService;
        this.externalListService = externalListService;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("generatedAt", Instant.now().toString());
        res.put("smtp", smtpDiagnosticService.current());
        res.put("gemini", geminiService.status());

        Map<String, Object> lists = new LinkedHashMap<>();
        lists.put("enabled", externalListService != null);
        if (externalListService != null) {
            lists.put("enforceThreat", externalListService.enforceThreat());
            lists.put("enforceAdTracker", externalListService.enforceAdTracker());
            lists.put("sources", externalListService.status());
        }
        res.put("externalLists", lists);
        return res;
    }
}
