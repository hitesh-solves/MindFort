package com.mindfort.mindfort.service;

import com.mindfort.mindfort.entity.AppUser;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Server-side only Gemini generateContent client. No key is ever logged or returned. */
@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);
    private static final String SYSTEM_PROMPT =
            "You are MindFort's concise focus and digital-wellbeing assistant. "
                    + "Give practical, non-judgmental guidance and keep answers short.";
    private static final Set<String> BLOCKED_FINISH_REASONS =
            Set.of("SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII");

    private final ConcurrentHashMap<String, Deque<Long>> requestWindows = new ConcurrentHashMap<>();

    @Value("${mindfort.gemini.enabled:true}")
    private boolean enabled;

    @Value("${mindfort.gemini.api-key:}")
    private String apiKey;

    @Value("${mindfort.gemini.model:gemini-4-hydrogen}")
    private String model;

    @Value("${mindfort.gemini.api-version:v1}")
    private String apiVersion;

    @Value("${mindfort.gemini.base-url:https://generativelanguage.googleapis.com}")
    private String baseUrl;

    @Value("${mindfort.gemini.timeout-ms:10000}")
    private int timeoutMs;

    @Value("${mindfort.gemini.max-prompt-chars:8000}")
    private int maxPromptChars;

    @Value("${mindfort.gemini.max-output-tokens:2048}")
    private int maxOutputTokens;

    @Value("${mindfort.gemini.max-output-chars:4000}")
    private int maxOutputChars;

    @Value("${mindfort.gemini.max-requests-per-minute:10}")
    private int maxRequestsPerMinute;

    private RestClient restClient;

    @PostConstruct
    public void initialize() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeout = Math.max(1000, timeoutMs);
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public boolean isConfigured() {
        return enabled && apiKey != null && !apiKey.isBlank() && restClient != null;
    }

    public Map<String, Object> status() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled);
        result.put("configured", isConfigured());
        result.put("model", model);
        result.put("apiVersion", apiVersion);
        return result;
    }

    public Map<String, Object> generate(String rawPrompt, AppUser user) {
        if (!enabled) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI assistance is disabled.");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI assistance is not configured. Ask the administrator to set GEMINI_API_KEY.");
        }
        String prompt = rawPrompt == null ? "" : rawPrompt.trim();
        if (prompt.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter a prompt.");
        }
        if (prompt.length() > Math.max(1, maxPromptChars)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Prompt is too long. Maximum is " + Math.max(1, maxPromptChars) + " characters.");
        }

        enforceRateLimit(user == null || user.getId() == null ? "anonymous" : user.getId());

        String text = callGemini(prompt);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("text", text);
        result.put("model", model);
        result.put("truncated", text.length() >= Math.max(1, maxOutputChars));
        return result;
    }

    /** Kept public so automated tests can replace the network call without a real key. */
    public String callGemini(String prompt) {
        Map<String, Object> requestBody = buildRequestBody(prompt);
        try {
            @SuppressWarnings("unchecked")
            ResponseEntity<Map> response = restClient.post()
                    .uri(endpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("x-goog-api-key", apiKey)
                    .body(requestBody)
                    .retrieve()
                    .toEntity(Map.class);
            Map body = response.getBody();
            if (body == null) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AI service returned no response.");
            }
            return extractText(body, Math.max(1, maxOutputChars));
        } catch (ApiException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            log.warn("[MindFort AI] Gemini request failed with HTTP {}", ex.getStatusCode().value());
            throw mapUpstreamStatus(ex.getStatusCode().value());
        } catch (ResourceAccessException ex) {
            log.warn("[MindFort AI] Gemini request timed out or could not connect.");
            throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "AI service timed out. Try again shortly.");
        } catch (Exception ex) {
            log.warn("[MindFort AI] Gemini request failed ({}).", ex.getClass().getSimpleName());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI service is temporarily unavailable.");
        }
    }

    private Map<String, Object> buildRequestBody(String prompt) {
        Map<String, Object> part = Map.of("text", prompt);
        Map<String, Object> content = Map.of("parts", List.of(part));
        Map<String, Object> generationConfig = Map.of(
                "maxOutputTokens", Math.max(1, maxOutputTokens));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", SYSTEM_PROMPT))));
        body.put("contents", List.of(content));
        body.put("generationConfig", generationConfig);
        return body;
    }

    private String endpoint() {
        String cleanBase = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        String cleanVersion = apiVersion == null ? "v1" : apiVersion.trim().replaceAll("^/+|/+$", "");
        return cleanBase + "/" + cleanVersion + "/models/" + model + ":generateContent";
    }

    private void enforceRateLimit(String key) {
        long now = System.currentTimeMillis();
        Deque<Long> times = requestWindows.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (times) {
            long windowStart = now - 60_000L;
            while (!times.isEmpty() && times.peekFirst() < windowStart) {
                times.pollFirst();
            }
            if (times.size() >= Math.max(1, maxRequestsPerMinute)) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "AI request limit reached. Try again shortly.");
            }
            times.addLast(now);
        }
    }

    private static ApiException mapUpstreamStatus(int status) {
        return switch (status) {
            case 400 -> new ApiException(HttpStatus.BAD_GATEWAY, "AI request was rejected.");
            case 401, 403 -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI service is not configured or unavailable.");
            case 404 -> new ApiException(HttpStatus.BAD_GATEWAY, "AI model is unavailable.");
            case 408, 504 -> new ApiException(HttpStatus.GATEWAY_TIMEOUT, "AI service timed out. Try again shortly.");
            case 429 -> new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI request limit reached. Try again shortly.");
            default -> new ApiException(HttpStatus.BAD_GATEWAY, "AI service is temporarily unavailable.");
        };
    }

    @SuppressWarnings("unchecked")
    public static String extractText(Map<String, Object> body, int maxOutputChars) {
        Object feedback = body.get("promptFeedback");
        if (feedback instanceof Map<?, ?> feedbackMap) {
            Object blockReason = feedbackMap.get("blockReason");
            if (blockReason != null && !String.valueOf(blockReason).isBlank()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AI request was blocked by safety filters.");
            }
        }

        Object rawCandidates = body.get("candidates");
        if (!(rawCandidates instanceof List<?> candidates) || candidates.isEmpty()
                || !(candidates.getFirst() instanceof Map<?, ?> candidate)) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI service returned no usable response.");
        }

        Object rawFinishReason = candidate.get("finishReason");
        String finishReason = rawFinishReason == null ? "" : String.valueOf(rawFinishReason);
        if (BLOCKED_FINISH_REASONS.contains(finishReason)) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI response was blocked by safety filters.");
        }

        Object rawContent = candidate.get("content");
        if (!(rawContent instanceof Map<?, ?> content)
                || !(content.get("parts") instanceof List<?> parts)) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI service returned no usable response.");
        }

        StringBuilder text = new StringBuilder();
        for (Object rawPart : parts) {
            if (rawPart instanceof Map<?, ?> part) {
                Object value = part.get("text");
                if (value != null) {
                    text.append(String.valueOf(value));
                }
            }
        }
        String result = text.toString().trim();
        if (result.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI service returned no usable response.");
        }
        int limit = Math.max(1, maxOutputChars);
        return result.length() <= limit ? result : result.substring(0, limit);
    }
}
