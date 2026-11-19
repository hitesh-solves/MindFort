package com.mindfort.mindfort.controller;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.GeminiService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Additive AI endpoints; the Gemini key never leaves the server. */
@RestController
@RequestMapping("/api/ai")
public class GeminiController {

    private final GeminiService geminiService;

    public GeminiController(GeminiService geminiService) {
        this.geminiService = geminiService;
    }

    private AppUser requireUser(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof AppUser user)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        return user;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return geminiService.status();
    }

    @PostMapping("/generate")
    public Map<String, Object> generate(Authentication auth, @RequestBody(required = false) Map<String, String> body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required.");
        }
        String prompt = body.get("prompt");
        if (prompt == null) {
            prompt = body.get("message");
        }
        if (prompt == null) {
            prompt = body.get("question");
        }
        return geminiService.generate(prompt, requireUser(auth));
    }
}
