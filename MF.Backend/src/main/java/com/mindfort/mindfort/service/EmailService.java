package com.mindfort.mindfort.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Autowired
    private SmtpConfiguration smtpConfiguration;

    @Autowired
    private SmtpDiagnosticService smtpDiagnosticService;

    @Value("${mindfort.otp.expiry-minutes:15}")
    private long otpExpiryMinutes = 15;

    public boolean isSmtpConfigured() {
        return smtpConfiguration != null && smtpConfiguration.isConfigured();
    }

    public SmtpStatus lastDeliveryStatus() {
        return smtpDiagnosticService == null
                ? SmtpStatus.NOT_CONFIGURED
                : smtpDiagnosticService.current().lastDeliveryStatus();
    }

    public boolean sendOtpEmail(String toEmail, String otp) {
        String text = "Your MindFort verification code is: " + otp + "\n\nThis code expires in "
                + Math.max(1, otpExpiryMinutes) + " minutes.";
        return sendMime("OTP email", toEmail, "MindFort email verification code", text);
    }

    public boolean sendPasswordResetEmail(String toEmail, String token, long expiryMinutes) {
        String text = "A password reset was requested for your MindFort account.\n\n"
                + "Paste this reset token into the MindFort password reset screen:\n\n"
                + token + "\n\n"
                + "It expires in " + Math.max(1, expiryMinutes) + " minutes. "
                + "If you did not request this, you can ignore this email.";
        return sendMime("password reset email", toEmail, "MindFort password reset", text);
    }

    public boolean sendFriendApprovalEmail(String partnerEmail, String requesterEmail, String featureLabel, String code) {
        String text = requesterEmail + " is asking for your approval to turn off \"" + featureLabel
                + "\" in MindFort.\n\nIf you agree, share this approval code: " + code;
        return sendMime("friend approval email", partnerEmail,
                "MindFort approval request from " + requesterEmail, text);
    }

    public boolean sendFriendInviteEmail(String inviteeEmail, String inviterEmail, String link) {
        String text = inviterEmail + " invited you to connect as an accountability partner in MindFort.\n\n";
        if (link != null && !link.isBlank()) {
            text += "Open this link to review and accept or decline the invitation:\n" + link + "\n\n"
                    + "If you do not have a MindFort account yet, you can create one first — "
                    + "the invitation will be waiting for you. The link expires in 7 days.";
        } else {
            text += "Open your MindFort dashboard to accept or decline the invitation.";
        }
        return sendMime("friend invitation email", inviteeEmail,
                "MindFort friend invitation from " + inviterEmail, text);
    }

    public boolean sendInviteDecisionEmail(String inviterEmail, String inviteeEmail, boolean accepted) {
        String text = inviteeEmail + (accepted
                ? " accepted your MindFort accountability partner invitation. You are now connected."
                : " declined your MindFort accountability partner invitation.");
        return sendMime("friend invitation decision email", inviterEmail,
                "MindFort invitation " + (accepted ? "accepted" : "declined"), text);
    }

    public boolean sendApprovalRequestEmail(String approverEmail, String requesterEmail,
                                            String featureLabel, String link) {
        String text = requesterEmail + " is asking for your approval to turn off \"" + featureLabel
                + "\" in MindFort.\n\nReview and approve or decline here:\n" + link
                + "\n\nThis link expires in 24 hours and can only be used once.";
        return sendMime("approval request email", approverEmail,
                "MindFort approval request from " + requesterEmail, text);
    }

    private boolean sendMime(String purpose, String toEmail, String subject, String text) {
        if (!isSmtpConfigured() || mailSender == null) {
            smtpDiagnosticService.recordDelivery(SmtpStatus.NOT_CONFIGURED);
            log.info("[MindFort Mail] {} was not sent because SMTP is not configured.", purpose);
            return false;
        }
        try {
            MimeMessage message = buildMessage(toEmail, subject, text);
            mailSender.send(message);
            smtpDiagnosticService.recordDelivery(SmtpStatus.READY);
            return true;
        } catch (Exception ex) {
            SmtpStatus status = SmtpFailureClassifier.classify(ex);
            smtpDiagnosticService.recordDelivery(status);
            // Raw exception text can contain sender details or server responses; never log it.
            log.warn("[MindFort Mail] {} delivery failed: {}", purpose, status);
            return false;
        }
    }

    private MimeMessage buildMessage(String toEmail, String subject, String text)
            throws MessagingException, UnsupportedEncodingException {
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
        helper.setFrom(smtpConfiguration.getFrom(), smtpConfiguration.getFromName());
        helper.setTo(toEmail);
        helper.setSubject(subject);
        helper.setText(text);
        return message;
    }
}
