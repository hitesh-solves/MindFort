package com.mindfort.mindfort;

import com.mindfort.mindfort.service.SmtpConfiguration;
import com.mindfort.mindfort.service.SmtpFailureClassifier;
import com.mindfort.mindfort.service.SmtpStatus;
import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class SmtpTransportConfigurationTests {
    @Test
    void port465SelectsImplicitSslWithoutStartTlsRequirement() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        SmtpConfiguration configuration = configured(sender, 465);
        ReflectionTestUtils.invokeMethod(configuration, "configureMailSender");
        assertTrue(configuration.missingVariables().isEmpty());
        assertEquals("true", sender.getJavaMailProperties().getProperty("mail.smtp.ssl.enable"));
        assertEquals("false", sender.getJavaMailProperties().getProperty("mail.smtp.starttls.enable"));
        assertEquals("false", sender.getJavaMailProperties().getProperty("mail.smtp.starttls.required"));
        assertEquals("abcdefghijklmnop", sender.getPassword());
    }

    @Test
    void port587SelectsRequiredStartTlsWithoutImplicitSsl() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        SmtpConfiguration configuration = configured(sender, 587);
        ReflectionTestUtils.invokeMethod(configuration, "configureMailSender");
        assertTrue(configuration.missingVariables().isEmpty());
        assertEquals("false", sender.getJavaMailProperties().getProperty("mail.smtp.ssl.enable"));
        assertEquals("true", sender.getJavaMailProperties().getProperty("mail.smtp.starttls.enable"));
        assertEquals("true", sender.getJavaMailProperties().getProperty("mail.smtp.starttls.required"));
    }

    @Test
    void classifiesNestedJavaMailNextExceptionInsteadOfOnlyMailSendException() {
        MessagingException chain = new MessagingException("delivery rejected");
        chain.setNextException(new AuthenticationFailedException("535 authentication failed"));
        MailSendException outer = new MailSendException("MailSendException", chain);
        assertEquals(SmtpStatus.AUTH_FAILED, SmtpFailureClassifier.classify(outer));
        assertEquals("SMTP_AUTHENTICATION", SmtpFailureClassifier.phase(outer));
        assertFalse(SmtpFailureClassifier.safeClassChain(outer).contains("535 authentication failed"));
    }

    @Test
    void replyCodeReadsProtocolStatusAndFallsBackToNone() {
        assertEquals("550", SmtpFailureClassifier.replyCode(
                new MessagingException("550 5.1.1 recipient address rejected")));
        assertEquals("none", SmtpFailureClassifier.replyCode(new MessagingException("boom")));
        assertEquals("none", SmtpFailureClassifier.replyCode(null));
    }

    @Test
    void invalidRecipientSummaryMasksRejectedRecipients() throws Exception {
        Address rejected = new InternetAddress("excuseme1190@gmail.com");
        SendFailedException failure = new SendFailedException(
                "550 5.1.1 rejected", null, new Address[0], new Address[0], new Address[]{rejected});
        String summary = SmtpFailureClassifier.invalidRecipientSummary(failure, value -> "MASK");
        assertEquals("MASK", summary);
        assertFalse(summary.contains("excuseme1190"));
        assertEquals("none", SmtpFailureClassifier.invalidRecipientSummary(
                new MessagingException("no recipients"), value -> "MASK"));
    }

    private static SmtpConfiguration configured(JavaMailSenderImpl sender, int port) {
        SmtpConfiguration c = new SmtpConfiguration(sender);
        ReflectionTestUtils.setField(c, "host", "smtp.gmail.com");
        ReflectionTestUtils.setField(c, "port", port);
        ReflectionTestUtils.setField(c, "username", "sender@gmail.com");
        ReflectionTestUtils.setField(c, "password", "abcd efgh ijkl mnop");
        ReflectionTestUtils.setField(c, "from", "sender@gmail.com");
        ReflectionTestUtils.setField(c, "fromName", "MindFort");
        ReflectionTestUtils.setField(c, "startTlsEnabled", true);
        ReflectionTestUtils.setField(c, "startTlsRequired", true);
        ReflectionTestUtils.setField(c, "sslEnabled", false);
        return c;
    }
}
