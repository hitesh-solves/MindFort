package com.mindfort.mindfort.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Resend HTTPS email transport (https://resend.com/docs/api-reference/emails/send-email).
 * Used instead of SMTP when RESEND_API_KEY is configured — Render blocks outbound
 * SMTP ports, while HTTPS 443 is always available. The API key is only ever sent as
 * an Authorization header and is never logged.
 */
@Component
public class ResendMailTransport {

    private static final Logger log = LoggerFactory.getLogger(ResendMailTransport.class);
    private static final String API_BASE = "https://api.resend.com";

    @Value("${RESEND_API_KEY:}")
    private String apiKey;

    @Value("${mindfort.mail.from:}")
    private String from;

    private final RestClient restClient;

    public ResendMailTransport() {
        this(defaultRestClient());
    }

    ResendMailTransport(RestClient restClient) {
        this.restClient = restClient;
    }

    private static RestClient defaultRestClient() {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(20));
        return RestClient.builder()
                .baseUrl(API_BASE)
                .requestFactory(factory)
                .build();
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank()
                && from != null && !from.isBlank();
    }

    /**
     * Sends one email through the Resend API. Returns true only when Resend accepts
     * the message (HTTP 200/201/202 with an id). Any HTTP error or transport failure
     * returns false; the caller logs the safe status code, never the response body
     * (which can echo request content).
     */
    public boolean send(String toEmail, String subject, String text, String html) {
        if (!isConfigured()) {
            return false;
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("from", from);
        payload.put("to", List.of(toEmail));
        payload.put("subject", subject);
        payload.put("text", text);
        if (html != null && !html.isBlank()) {
            payload.put("html", html);
        }
        try {
            restClient.post()
                    .uri("/emails")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey.trim())
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (RestClientResponseException ex) {
            log.warn("[Resend] send failed status={} (response body suppressed)", ex.getStatusCode().value());
            return false;
        } catch (Exception ex) {
            log.warn("[Resend] send failed errorClass={}", ex.getClass().getSimpleName());
            return false;
        }
    }
}
