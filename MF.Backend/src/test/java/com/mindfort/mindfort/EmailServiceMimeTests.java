package com.mindfort.mindfort;

import com.mindfort.mindfort.service.EmailService;
import com.mindfort.mindfort.service.SmtpConfiguration;
import com.mindfort.mindfort.service.SmtpDiagnosticService;
import jakarta.mail.Address;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Test-only mail spy: captures MIME messages without connecting to SMTP. */
class EmailServiceMimeTests {

    private static final String VERIFIED_SENDER = "verified.sender@example.test";

    private JavaMailSender mailSender;
    private SmtpConfiguration configuration;
    private EmailService emailService;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(
                invocation -> new MimeMessage(Session.getInstance(new Properties())));

        configuration = new SmtpConfiguration(mailSender);
        ReflectionTestUtils.setField(configuration, "host", "smtp.example.test");
        ReflectionTestUtils.setField(configuration, "port", 587);
        ReflectionTestUtils.setField(configuration, "username", VERIFIED_SENDER);
        ReflectionTestUtils.setField(configuration, "password", "test-only-placeholder");
        ReflectionTestUtils.setField(configuration, "from", VERIFIED_SENDER);
        ReflectionTestUtils.setField(configuration, "fromName", "MindFort");

        SmtpDiagnosticService diagnostics = new SmtpDiagnosticService(configuration, mailSender);
        diagnostics.initialize();

        emailService = new EmailService();
        ReflectionTestUtils.setField(emailService, "mailSender", mailSender);
        ReflectionTestUtils.setField(emailService, "smtpConfiguration", configuration);
        ReflectionTestUtils.setField(emailService, "smtpDiagnosticService", diagnostics);
        ReflectionTestUtils.setField(emailService, "otpExpiryMinutes", 15L);
    }

    @Test
    void otpEmailUsesMindFortDisplayNameAndDynamicRecipient() throws Exception {
        assertTrue(emailService.sendOtpEmail("otp.recipient@example.test", "123456"));

        MimeMessage message = capturedMessage();
        assertFromAndRecipient(message, "otp.recipient@example.test");
        assertEquals("MindFort email verification code", message.getSubject());
        assertTrue(message.getContent().toString().contains("123456"));
        assertTrue(message.getContent().toString().contains("15 minutes"));
    }

    @Test
    void passwordResetEmailUsesMindFortDisplayNameAndDynamicRecipient() throws Exception {
        assertTrue(emailService.sendPasswordResetEmail("reset.recipient@example.test", "reset-token-value", 20));

        MimeMessage message = capturedMessage();
        assertFromAndRecipient(message, "reset.recipient@example.test");
        assertEquals("MindFort password reset", message.getSubject());
        assertTrue(message.getContent().toString().contains("reset-token-value"));
        assertTrue(message.getContent().toString().contains("20 minutes"));
    }

    @Test
    void friendApprovalEmailUsesMindFortDisplayNameAndPartnerRecipient() throws Exception {
        assertTrue(emailService.sendFriendApprovalEmail(
                "partner.recipient@example.test", "requester@example.test", "adult", "654321"));

        MimeMessage message = capturedMessage();
        assertFromAndRecipient(message, "partner.recipient@example.test");
        assertEquals("MindFort approval request from requester@example.test", message.getSubject());
        assertTrue(message.getContent().toString().contains("654321"));
    }

    @Test
    void accountabilityInvitationContainsSeparateAcceptAndRejectConfirmationLinks() throws Exception {
        String link = "https://mindfort.example/api/accountability/invite/action?token=unique-token";
        assertTrue(emailService.sendFriendInviteEmail(
                "partner.recipient@example.test", "trusted.person@example.test", link));

        MimeMessage message = capturedMessage();
        assertEquals("MindFort Accountability Partner request from trusted.person@example.test", message.getSubject());
        String html = findHtmlPart(message);
        assertFalse(html.isBlank(), describeMime(message));
        assertTrue(html.contains(link + "&amp;decision=accept"));
        assertTrue(html.contains(link + "&amp;decision=reject"));
        assertTrue(html.contains("Opening a button shows a confirmation page"));
        assertFalse(html.contains("create an account"));
    }

    @Test
    void displayNameCanBeOverriddenByConfiguration() throws Exception {
        ReflectionTestUtils.setField(configuration, "fromName", "MindFort Support");

        assertTrue(emailService.sendOtpEmail("override.recipient@example.test", "111111"));

        Address[] from = capturedMessage().getFrom();
        assertNotNull(from);
        assertEquals(1, from.length);
        InternetAddress fromAddress = (InternetAddress) from[0];
        assertEquals("MindFort Support", fromAddress.getPersonal());
        assertEquals(VERIFIED_SENDER, fromAddress.getAddress());
    }

    private MimeMessage capturedMessage() {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        return captor.getValue();
    }

    private String findHtmlPart(Part part) throws Exception {
        Object content = part.getContent();
        if (part.isMimeType("text/html") && content instanceof String text) return text;
        if (content instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                String nested = findHtmlPart(multipart.getBodyPart(i));
                if (!nested.isBlank()) return nested;
            }
        }
        return "";
    }

    private String describeMime(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof Multipart multipart) {
            StringBuilder out = new StringBuilder(part.getContentType()).append('[').append(multipart.getCount()).append(']');
            for (int i = 0; i < multipart.getCount(); i++) out.append(' ').append(describeMime(multipart.getBodyPart(i)));
            return out.toString();
        }
        return part.getContentType();
    }

    private void assertFromAndRecipient(MimeMessage message, String expectedRecipient) throws Exception {
        Address[] from = message.getFrom();
        assertNotNull(from);
        assertEquals(1, from.length);
        assertTrue(from[0] instanceof InternetAddress);
        InternetAddress fromAddress = (InternetAddress) from[0];
        assertEquals("MindFort", fromAddress.getPersonal());
        assertEquals(VERIFIED_SENDER, fromAddress.getAddress());
        assertEquals("MindFort <" + VERIFIED_SENDER + ">", fromAddress.toString());

        Address[] recipients = message.getAllRecipients();
        assertNotNull(recipients);
        assertEquals(1, recipients.length);
        assertTrue(recipients[0] instanceof InternetAddress);
        assertEquals(expectedRecipient, ((InternetAddress) recipients[0]).getAddress());
    }
}
