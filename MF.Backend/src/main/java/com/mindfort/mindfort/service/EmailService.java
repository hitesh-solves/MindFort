package com.mindfort.mindfort.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMultipart;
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

    @Autowired(required = false)
    private ResendMailTransport resendTransport;

    @Value("${mindfort.otp.expiry-minutes:15}")
    private long otpExpiryMinutes = 15;

    public boolean isSmtpConfigured() {
        // Callers use this as "can this instance send email at all" — true when either
        // the SMTP transport or the Resend HTTPS transport is configured.
        return (smtpConfiguration != null && smtpConfiguration.isConfigured())
                || (resendTransport != null && resendTransport.isConfigured());
    }

    public SmtpStatus lastDeliveryStatus() {
        return smtpDiagnosticService == null
                ? SmtpStatus.NOT_CONFIGURED
                : smtpDiagnosticService.current().lastDeliveryStatus();
    }

    public String lastDeliveryErrorClass() {
        return smtpDiagnosticService == null ? null : smtpDiagnosticService.current().lastDeliveryErrorClass();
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
        String accept = link + "&decision=accept";
        String reject = link + "&decision=reject";
        String text = inviterEmail + " invited you to become their Accountability Partner in MindFort.\n\n"
                + "Choose one action. Opening a link only shows a confirmation page; it does not change the invitation.\n\n"
                + "Accept: " + accept + "\nReject: " + reject + "\n\n"
                + "These links expire in 7 days and can be used once.";
        String html = "<div style='font-family:Arial,sans-serif;color:#28313b;max-width:560px;margin:auto'>"
                + "<h2 style='color:#ef5b4e'>MindFort Accountability Partner request</h2>"
                + "<p><strong>" + htmlEscape(inviterEmail) + "</strong> invited you to become their Accountability Partner.</p>"
                + "<p>This connection helps them stay accountable while using MindFort.</p>"
                + "<p style='margin:28px 0'><a href='" + htmlEscape(accept) + "' style='background:#ef5b4e;color:#fff;padding:12px 22px;border-radius:7px;text-decoration:none;margin-right:10px'>Accept</a>"
                + "<a href='" + htmlEscape(reject) + "' style='background:#f1f2f4;color:#303943;padding:12px 22px;border-radius:7px;text-decoration:none'>Reject</a></p>"
                + "<p>Opening a button shows a confirmation page. Your choice is recorded only when you confirm there. "
                + "Links expire in 7 days and work once.</p></div>";
        return sendMime("friend invitation email", inviteeEmail,
                "MindFort Accountability Partner request from " + inviterEmail, text, html);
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
        return sendApprovalRequestEmail(approverEmail, requesterEmail, featureLabel, link, "Accept", "Reject");
    }

    /**
     * Action-specific approval email. The button labels describe the exact action the
     * partner is authorizing ("Grant Access", "Approve Removal", "Approve Deletion"), so a
     * partner can never mistake one request for another. The decision is only recorded on
     * the confirmation page, never by opening the link.
     */
    public boolean sendApprovalRequestEmail(String approverEmail, String requesterEmail,
                                            String featureLabel, String link,
                                            String approveLabel, String rejectLabel) {
        String text = requesterEmail + " is requesting your permission: " + featureLabel
                + ".  (MindFort Accountability Partner)\n\nReview and choose an action:\n\n"
                + approveLabel + ": " + link + "&decision=approve\n"
                + rejectLabel + ": " + link + "&decision=reject"
                + "\n\nOpening a link only shows a confirmation page; the decision is recorded after you submit it. "
                + "This link expires in 24 hours and can only be used once.";
        String accept = htmlEscape(link + "&decision=approve");
        String reject = htmlEscape(link + "&decision=reject");
        String html = "<div style='font-family:Arial,sans-serif;color:#28313b;max-width:560px;margin:auto'>"
                + "<h2 style='color:#ef5b4e'>MindFort authorization request</h2><p><strong>"
                + htmlEscape(requesterEmail) + "</strong> is requesting your permission: <strong>"
                + htmlEscape(featureLabel) + "</strong>.</p>"
                + "<p>Choose an action. The confirmation page records the decision only after you submit it.</p>"
                + "<p style='margin:28px 0'><a href='" + accept + "' style='background:#ef5b4e;color:#fff;padding:12px 22px;border-radius:7px;text-decoration:none;margin-right:10px'>"
                + htmlEscape(approveLabel) + "</a>"
                + "<a href='" + reject + "' style='background:#f1f2f4;color:#303943;padding:12px 22px;border-radius:7px;text-decoration:none'>"
                + htmlEscape(rejectLabel) + "</a></p>"
                + "<p>This request expires in 24 hours and can be used once.</p></div>";
        return sendMime("approval request email", approverEmail,
                "MindFort approval request from " + requesterEmail, text, html);
    }

    private boolean sendMime(String purpose, String toEmail, String subject, String text) {
        return sendMime(purpose, toEmail, subject, text, null);
    }

    private boolean sendMime(String purpose, String toEmail, String subject, String text, String html) {
        String correlationId = correlationId();
        String recipient = toEmail == null ? "" : toEmail.trim();
        if (recipient.isEmpty()) {
            log.warn("[MindFort Mail] id={} purpose=\"{}\" status=SKIPPED reason=blank-recipient", correlationId, purpose);
            return false;
        }
        if (resendTransport != null && resendTransport.isConfigured()) {
            return sendViaResend(correlationId, purpose, recipient, subject, text, html);
        }
        if (!isSmtpConfigured() || mailSender == null) {
            smtpDiagnosticService.recordDelivery(SmtpStatus.NOT_CONFIGURED);
            log.warn("[MindFort Mail] id={} purpose=\"{}\" recipient={} status=FAILED category=NOT_CONFIGURED",
                    correlationId, purpose, maskEmail(recipient));
            return false;
        }
        String transport = smtpConfiguration.getHost() + ":" + smtpConfiguration.getPort();
        try {
            MimeMessage message = buildMessage(recipient, subject, text, html);
            mailSender.send(message);
            smtpDiagnosticService.recordDelivery(SmtpStatus.READY);
            // SMTP acceptance is NOT proof of inbox delivery: the relay returning 250 only
            // means it took responsibility for the message. Log both the masked target and
            // this distinction so a per-recipient delivery difference can be investigated.
            log.info("[MindFort Mail] id={} purpose=\"{}\" recipient={} status=SMTP_ACCEPTED transport={} "
                            + "note=\"relay accepted the message; inbox delivery is not confirmed by SMTP\"",
                    correlationId, purpose, maskEmail(recipient), transport);
            return true;
        } catch (Exception ex) {
            SmtpStatus status = SmtpFailureClassifier.classify(ex);
            smtpDiagnosticService.recordDelivery(status, ex);
            // Log only non-sensitive protocol facts: reply code, masked rejected recipients,
            // failure phase and the exception CLASS CHAIN (never raw messages — they can carry
            // credentials or server responses).
            log.warn("[MindFort Mail] id={} purpose=\"{}\" recipient={} status=FAILED category={} replyCode={} "
                            + "rejectedRecipients={} transport={} phase={} chain={}",
                    correlationId, purpose, maskEmail(recipient), status,
                    SmtpFailureClassifier.replyCode(ex),
                    SmtpFailureClassifier.invalidRecipientSummary(ex, EmailService::maskEmail),
                    transport, SmtpFailureClassifier.phase(ex), SmtpFailureClassifier.safeClassChain(ex));
            return false;
        }
    }

    /**
     * HTTPS transport path (Resend). Success is only reported when the API accepts the
     * message; failures are logged with the HTTP status code, never the response body.
     */
    private boolean sendViaResend(String correlationId, String purpose, String recipient,
                                  String subject, String text, String html) {
        if (resendTransport.send(recipient, subject, text, html)) {
            smtpDiagnosticService.recordDelivery(SmtpStatus.READY);
            log.info("[MindFort Mail] id={} purpose=\"{}\" recipient={} status=API_ACCEPTED transport=resend "
                            + "note=\"provider accepted the message; inbox delivery is not confirmed\"",
                    correlationId, purpose, maskEmail(recipient));
            return true;
        }
        smtpDiagnosticService.recordDelivery(SmtpStatus.CONNECTION_FAILED);
        log.warn("[MindFort Mail] id={} purpose=\"{}\" recipient={} status=FAILED category=RESEND_API transport=resend",
                correlationId, purpose, maskEmail(recipient));
        return false;
    }

    /**
     * Correlation id tying every log line of one delivery attempt together. Prefers the
     * caller's {@code X-Request-ID} header when the send runs inside an HTTP request, so a
     * delivery can be matched to the request that triggered it; otherwise a short random id.
     */
    private static String correlationId() {
        try {
            org.springframework.web.context.request.RequestAttributes attributes =
                    org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servletAttributes) {
                String header = servletAttributes.getRequest().getHeader("X-Request-ID");
                if (header != null && !header.isBlank() && header.length() <= 64) {
                    return header.trim();
                }
            }
        } catch (RuntimeException ignored) {
            // No request context (e.g. scheduled/manual send): fall back to a random id.
        }
        return java.util.UUID.randomUUID().toString().substring(0, 8);
    }

    private MimeMessage buildMessage(String toEmail, String subject, String text, String html)
            throws MessagingException, UnsupportedEncodingException {
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
        helper.setFrom(smtpConfiguration.getFrom(), smtpConfiguration.getFromName());
        helper.setTo(toEmail);
        helper.setSubject(subject);
        if (html == null) {
            helper.setText(text);
        } else {
            MimeMultipart alternatives = new MimeMultipart("alternative");
            MimeBodyPart plainPart = new MimeBodyPart();
            plainPart.setText(text, StandardCharsets.UTF_8.name());
            MimeBodyPart htmlPart = new MimeBodyPart();
            htmlPart.setText(html, StandardCharsets.UTF_8.name(), "html");
            alternatives.addBodyPart(plainPart);
            alternatives.addBodyPart(htmlPart);
            message.setContent(alternatives);
            message.saveChanges();
        }
        return message;
    }

    private static String htmlEscape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** Partial address for logs: keeps a short local-part prefix and the domain only. */
    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return "(blank)";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = email.substring(0, at);
        String domain = email.substring(at);
        String head = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return head + "***" + domain;
    }
}
