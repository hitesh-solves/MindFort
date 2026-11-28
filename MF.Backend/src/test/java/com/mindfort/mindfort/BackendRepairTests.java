package com.mindfort.mindfort;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.entity.PasswordResetToken;
import com.mindfort.mindfort.repository.AppUserRepository;
import com.mindfort.mindfort.repository.EmailOtpRepository;
import com.mindfort.mindfort.repository.PasswordResetTokenRepository;
import com.mindfort.mindfort.repository.UserSessionRepository;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.EmailService;
import com.mindfort.mindfort.service.ExternalListService;
import com.mindfort.mindfort.service.GeminiService;
import com.mindfort.mindfort.service.MindfortService;
import com.mindfort.mindfort.service.SmtpConfiguration;
import com.mindfort.mindfort.service.SmtpDiagnosticService;
import com.mindfort.mindfort.service.SmtpFailureClassifier;
import com.mindfort.mindfort.service.SmtpStatus;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLHandshakeException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;

@SpringBootTest
class BackendRepairTests {

    @Autowired
    private MindfortService service;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private EmailOtpRepository otpRepository;

    @Autowired
    private PasswordResetTokenRepository resetRepository;

    @Autowired
    private UserSessionRepository sessionRepository;

    @Autowired
    private SmtpConfiguration smtpConfiguration;

    @Autowired
    private SmtpDiagnosticService smtpDiagnosticService;

    @MockitoSpyBean
    private EmailService emailService;

    @MockitoSpyBean
    private GeminiService geminiService;

    @MockitoSpyBean
    private ExternalListService externalListService;

    @BeforeEach
    void resetSpies() {
        reset(emailService, geminiService, externalListService);
        smtpDiagnosticService.recordDelivery(SmtpStatus.NOT_CONFIGURED);
    }

    private AppUser createVerifiedUser(String prefix) {
        String email = prefix + "-" + System.nanoTime() + "@example.com";
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(invocation -> {
            capturedOtp.set(invocation.getArgument(1));
            return true;
        }).when(emailService).sendOtpEmail(anyString(), anyString());

        service.signup(email, "SecurePass123!");
        AppUser user = userRepository.findByEmail(email).orElseThrow();
        service.verifyOtp(user, capturedOtp.get());
        return userRepository.findByEmail(email).orElseThrow();
    }

    @Test
    void smtpConfigurationReportsMissingVariableNamesOnly() {
        List<String> missing = smtpConfiguration.missingVariables();
        assertTrue(missing.contains("SMTP_HOST or MAIL_HOST"));
        assertTrue(missing.contains("SMTP_USER or MAIL_USERNAME or MAIL_USER"));
        assertTrue(missing.contains("SMTP_PASS or MAIL_PASSWORD or MAIL_APP_PASSWORD"));
        assertTrue(missing.contains("MINDFORT_MAIL_FROM or MAIL_FROM"));
        assertFalse(smtpConfiguration.isConfigured());

        SmtpDiagnosticService.Report report = smtpDiagnosticService.current();
        assertEquals(SmtpStatus.NOT_CONFIGURED, report.status());
        assertFalse(report.toString().contains("password"));
        assertFalse(report.toString().contains("secret"));
    }

    @Test
    void gmailGroupedAppPasswordIsNormalizedForReadinessAndActualDelivery() {
        org.springframework.mail.javamail.JavaMailSenderImpl sender =
                new org.springframework.mail.javamail.JavaMailSenderImpl();
        SmtpConfiguration config = new SmtpConfiguration(sender);
        ReflectionTestUtils.setField(config, "host", "smtp.gmail.com");
        ReflectionTestUtils.setField(config, "password", "abcd efgh ijkl mnop");

        ReflectionTestUtils.invokeMethod(config, "normalizeGmailAppPasswordForDelivery");

        assertEquals("abcdefghijklmnop", ReflectionTestUtils.invokeMethod(config, "getPassword"));
        assertEquals("abcdefghijklmnop", sender.getPassword());
    }

    @Test
    void smtpFailuresAreClassifiedPrecisely() {
        assertEquals(SmtpStatus.AUTH_FAILED,
                SmtpFailureClassifier.classify(new AuthenticationFailedException("535 bad credentials")));
        assertEquals(SmtpStatus.TIMEOUT,
                SmtpFailureClassifier.classify(new SocketTimeoutException("connection timed out")));
        assertEquals(SmtpStatus.CONNECTION_FAILED,
                SmtpFailureClassifier.classify(new ConnectException("connection refused")));
        assertEquals(SmtpStatus.TLS_FAILED,
                SmtpFailureClassifier.classify(new SSLHandshakeException("PKIX certificate failure")));
        assertEquals(SmtpStatus.SENDER_FROM_MISMATCH,
                SmtpFailureClassifier.classify(new MessagingException("550 sender address rejected")));
        assertEquals(SmtpStatus.UNKNOWN_FAILURE,
                SmtpFailureClassifier.classify(new MessagingException("unexpected response")));
    }

    @Test
    void geminiStatusIsSafeAndResponseParsingRejectsBlocks() {
        Map<String, Object> status = geminiService.status();
        assertEquals(false, status.get("configured"));
        assertFalse(status.toString().contains("apiKey"));

        Map<String, Object> valid = Map.of(
                "candidates", List.of(Map.of(
                        "finishReason", "STOP",
                        "content", Map.of("parts", List.of(Map.of("text", "Focus for 25 minutes.")))))
        );
        assertEquals("Focus for 25 minutes.", GeminiService.extractText(valid, 100));

        ApiException blocked = assertThrows(ApiException.class,
                () -> GeminiService.extractText(Map.of("promptFeedback", Map.of("blockReason", "SAFETY")), 100));
        assertEquals(HttpStatus.BAD_GATEWAY, blocked.getStatus());
    }

    @Test
    void geminiRateLimitIsEnforcedWithoutRealNetworkOrKey() {
        Object originalEnabled = ReflectionTestUtils.getField(geminiService, "enabled");
        Object originalKey = ReflectionTestUtils.getField(geminiService, "apiKey");
        Object originalLimit = ReflectionTestUtils.getField(geminiService, "maxRequestsPerMinute");
        @SuppressWarnings("unchecked")
        Map<String, Deque<Long>> windows =
                (Map<String, Deque<Long>>) ReflectionTestUtils.getField(geminiService, "requestWindows");
        AppUser user = createVerifiedUser("ai-limit");
        try {
            ReflectionTestUtils.setField(geminiService, "enabled", true);
            ReflectionTestUtils.setField(geminiService, "apiKey", "unit-test-placeholder");
            ReflectionTestUtils.setField(geminiService, "maxRequestsPerMinute", 1);
            windows.clear();
            doReturn("Short answer.").when(geminiService).callGemini(anyString());

            Map<String, Object> first = geminiService.generate("Give me a focus tip.", user);
            assertEquals("Short answer.", first.get("text"));
            assertFalse(first.toString().contains("unit-test-placeholder"));

            ApiException limited = assertThrows(ApiException.class,
                    () -> geminiService.generate("Another tip.", user));
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, limited.getStatus());
        } finally {
            ReflectionTestUtils.setField(geminiService, "enabled", originalEnabled);
            ReflectionTestUtils.setField(geminiService, "apiKey", originalKey);
            ReflectionTestUtils.setField(geminiService, "maxRequestsPerMinute", originalLimit);
            windows.clear();
            service.deleteAccount(user);
        }
    }

    @Test
    void externalListParserHandlesOfficialFeedFormats() {
        String content = String.join("\n",
                "# OISD plain/wildcard format",
                "ads.example.com",
                "||tracker.example.net^",
                "*.wild.example.org",
                "address=/dnsmasq.example.edu/",
                "0.0.0.0 hosts.example.io",
                "127.0.0.1 localhost",
                "1.2.3.4"
        );
        Set<String> parsed = ExternalListService.parseDomains(content);
        assertTrue(parsed.contains("ads.example.com"));
        assertTrue(parsed.contains("tracker.example.net"));
        assertTrue(parsed.contains("wild.example.org"));
        assertTrue(parsed.contains("dnsmasq.example.edu"));
        assertTrue(parsed.contains("hosts.example.io"));
        assertFalse(parsed.contains("localhost"));
        assertFalse(parsed.contains("1.2.3.4"));
    }

    @Test
    void externalListStatusDegradesGracefullyWithoutUrlhausKey() {
        List<ExternalListService.SourceStatus> statuses = externalListService.status();
        assertEquals(5, statuses.size());
        ExternalListService.SourceStatus urlhaus = statuses.stream()
                .filter(s -> "urlhaus".equals(s.id()))
                .findFirst()
                .orElseThrow();
        assertFalse(urlhaus.enabled());
        assertFalse(urlhaus.loaded());
        assertEquals("URLHAUS_AUTH_KEY is required", urlhaus.lastError());
    }

    @Test
    void externalIntelligenceBlocksSeparatelyAndWhitelistStillWins() {
        AppUser user = createVerifiedUser("external-rules");
        @SuppressWarnings("unchecked")
        Map<String, Set<String>> threat =
                (Map<String, Set<String>>) ReflectionTestUtils.getField(externalListService, "threatDomains");
        @SuppressWarnings("unchecked")
        Map<String, Set<String>> ads =
                (Map<String, Set<String>>) ReflectionTestUtils.getField(externalListService, "adTrackerDomains");
        try {
            threat.put("urlhaus", Set.of("malware.example.com"));
            ads.put("oisd", Set.of("ads.example.com"));

            Map<String, Object> malware = service.evaluateTarget(
                    user, "https://malware.example.com/payload", "site");
            assertEquals(true, malware.get("blocked"));
            assertEquals("external_threat", malware.get("reason"));
            assertTrue(String.valueOf(malware.get("matchedRule")).contains("URLhaus"));

            Map<String, Object> ad = service.evaluateTarget(
                    user, "https://ads.example.com/banner.js", "site");
            assertEquals(true, ad.get("blocked"));
            assertEquals("external_ad_tracker", ad.get("reason"));
            assertTrue(String.valueOf(ad.get("matchedRule")).contains("OISD"));

            service.addBlockRule(user, "white", "sites", "malware.example.com", null);
            Map<String, Object> allowed = service.evaluateTarget(
                    user, "https://malware.example.com/payload", "site");
            assertEquals(false, allowed.get("blocked"));
            assertEquals("whitelisted_site", allowed.get("reason"));
        } finally {
            threat.clear();
            ads.clear();
            service.deleteAccount(user);
        }
    }

    @Test
    void forgotPasswordReportsDeliveryFailureWithoutExposingToken() {
        AppUser user = createVerifiedUser("reset-delivery");
        AtomicReference<String> sentToken = new AtomicReference<>();

        Map<String, Object> notConfigured = service.forgotPassword(user.getEmail());
        assertEquals(false, notConfigured.get("deliveryConfigured"));
        assertEquals("NOT_CONFIGURED", notConfigured.get("emailFailure"));

        doReturn(true).when(emailService).isSmtpConfigured();
        doAnswer(invocation -> {
            sentToken.set(invocation.getArgument(1));
            smtpDiagnosticService.recordDelivery(SmtpStatus.AUTH_FAILED);
            return false;
        }).when(emailService).sendPasswordResetEmail(anyString(), anyString(), anyLong());

        Map<String, Object> response = service.forgotPassword(user.getEmail());
        assertEquals(true, response.get("deliveryConfigured"));
        assertEquals("AUTH_FAILED", response.get("emailFailure"));
        assertFalse(response.toString().contains(sentToken.get()));

        PasswordResetToken record = resetRepository.findByEmail(user.getEmail()).orElseThrow();
        assertNull(record.getTokenHash());
        assertNull(record.getUserId());
        service.deleteAccount(user);
    }

    @Test
    void logoutRevokesOnlyCurrentSessionAndDeleteAccountCleansAuthRows() {
        AppUser user = createVerifiedUser("sessions");
        String first = (String) service.login(user.getEmail(), "SecurePass123!").get("token");
        String second = (String) service.login(user.getEmail(), "SecurePass123!").get("token");

        service.logout(first);
        assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(first, Instant.now()).isEmpty());
        assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(second, Instant.now()).isPresent());

        String email = user.getEmail();
        service.deleteAccount(user);
        assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(second, Instant.now()).isEmpty());
        assertTrue(otpRepository.findByEmail(email).isEmpty());
        assertTrue(resetRepository.findByEmail(email).isEmpty());
        assertTrue(userRepository.findByEmail(email).isEmpty());
    }
}
