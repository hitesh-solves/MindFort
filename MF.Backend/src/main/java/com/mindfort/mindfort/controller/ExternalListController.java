package com.mindfort.mindfort.controller;

import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.ExternalListService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Additive controls for cached, attributed external domain sources. */
@RestController
@RequestMapping("/api/external-lists")
public class ExternalListController {

    private final ExternalListService externalListService;

    public ExternalListController(ExternalListService externalListService) {
        this.externalListService = externalListService;
    }

    @GetMapping("/status")
    public List<ExternalListService.SourceStatus> status() {
        return externalListService.status();
    }

    @PostMapping("/refresh")
    public List<ExternalListService.SourceStatus> refresh(
            @RequestParam(required = false) String source
    ) {
        if (source == null || source.isBlank()) {
            return externalListService.refreshAll();
        }
        return List.of(externalListService.refresh(source, true));
    }

    @PutMapping("/{source}/enabled")
    public ExternalListService.SourceStatus setEnabled(
            @PathVariable String source,
            @RequestBody(required = false) Map<String, Object> body
    ) {
        if (body == null || !body.containsKey("enabled")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "enabled is required.");
        }
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        return externalListService.setEnabled(source, enabled);
    }
}
