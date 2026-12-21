package com.mindfort.mindfort.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class ResendMailTransportTests {

    private MockRestServiceServer server;
    private ResendMailTransport transport;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        server = MockRestServiceServer.bindTo(builder).build();
        transport = new ResendMailTransport(builder.build());
        ReflectionTestUtils.setField(transport, "apiKey", "re_test_key");
        ReflectionTestUtils.setField(transport, "from", "MindFort <no-reply@example.com>");
    }

    @Test
    void notConfiguredWithoutApiKey() {
        ReflectionTestUtils.setField(transport, "apiKey", "");
        assertFalse(transport.isConfigured());
        assertFalse(transport.send("user@example.com", "Subject", "text", null));
        server.verify();
    }

    @Test
    void sendsEmailAndReturnsTrueOnAcceptance() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer re_test_key"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.from").value("MindFort <no-reply@example.com>"))
                .andExpect(jsonPath("$.to[0]").value("user@example.com"))
                .andExpect(jsonPath("$.subject").value("Your code"))
                .andExpect(jsonPath("$.text").exists())
                .andRespond(withSuccess("{\"id\":\"email_123\"}", MediaType.APPLICATION_JSON));
        assertTrue(transport.send("user@example.com", "Your code", "code is 123456", null));
        server.verify();
    }

    @Test
    void includesHtmlPartWhenProvided() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(jsonPath("$.html").exists())
                .andRespond(withSuccess("{\"id\":\"email_123\"}", MediaType.APPLICATION_JSON));
        assertTrue(transport.send("user@example.com", "Subject", "plain", "<p>html</p>"));
        server.verify();
    }

    @Test
    void returnsFalseOnAuthenticationFailure() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Invalid API key\"}"));
        assertFalse(transport.send("user@example.com", "Subject", "text", null));
        server.verify();
    }

    @Test
    void returnsFalseOnRateLimit() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Rate limit exceeded\"}"));
        assertFalse(transport.send("user@example.com", "Subject", "text", null));
        server.verify();
    }

    @Test
    void returnsFalseOnServerError() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Internal error\"}"));
        assertFalse(transport.send("user@example.com", "Subject", "text", null));
        server.verify();
    }

    @Test
    void returnsFalseOnTransportFailure() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(request -> { throw new java.io.IOException("connection reset"); });
        assertFalse(transport.send("user@example.com", "Subject", "text", null));
        server.verify();
    }
}
