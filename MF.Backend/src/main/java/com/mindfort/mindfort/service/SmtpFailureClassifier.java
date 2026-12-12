package com.mindfort.mindfort.service;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import org.springframework.mail.MailAuthenticationException;

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

/** Classifies mail failures without retaining or logging raw messages. */
public final class SmtpFailureClassifier {

    private static final Pattern AUTH_CODE = Pattern.compile(".*\\b(?:530|534|535|538)\\b.*");
    private static final Pattern SENDER_CODE = Pattern.compile(".*\\b(?:550|553|554)\\b.*");
    /** First SMTP-style reply code (2xx/4xx/5xx) found in an exception chain. */
    private static final Pattern SMTP_CODE = Pattern.compile("\\b([245]\\d\\d)\\b");

    private SmtpFailureClassifier() {
    }

    /**
     * Best-effort SMTP reply code (e.g. "250", "550") for a delivery failure, or "none".
     * The code is a protocol status, never message content, so it is safe to log.
     */
    public static String replyCode(Exception exception) {
        if (exception == null) return "none";
        for (Throwable current : chain(exception)) {
            String reflective = reflectiveReturnCode(current);
            if (reflective != null) return reflective;
        }
        for (Throwable current : chain(exception)) {
            String message = current.getMessage();
            if (message == null) continue;
            java.util.regex.Matcher matcher = SMTP_CODE.matcher(message);
            if (matcher.find()) return matcher.group(1);
        }
        return "none";
    }

    /**
     * Masked list of recipients the server explicitly rejected (RCPT TO), or "none".
     * The supplied masker keeps full addresses out of the logs.
     */
    public static String invalidRecipientSummary(Exception exception, java.util.function.UnaryOperator<String> masker) {
        if (exception == null) return "none";
        java.util.LinkedHashSet<String> masked = new java.util.LinkedHashSet<>();
        for (Throwable current : chain(exception)) {
            if (current instanceof jakarta.mail.SendFailedException sendFailed) {
                jakarta.mail.Address[] invalid = sendFailed.getInvalidAddresses();
                if (invalid == null) continue;
                for (jakarta.mail.Address address : invalid) {
                    if (address != null) masked.add(masker.apply(address.toString()));
                }
            }
        }
        return masked.isEmpty() ? "none" : String.join(",", masked);
    }

    /** Bounded breadth-first traversal of a mail exception chain (cause / nextException / suppressed). */
    private static java.util.List<Throwable> chain(Exception exception) {
        java.util.List<Throwable> ordered = new java.util.ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> pending = new ArrayDeque<>();
        pending.add(exception);
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 32) {
            Throwable current = pending.removeFirst();
            if (!seen.add(current)) continue;
            ordered.add(current);
            if (current.getCause() != null) pending.addLast(current.getCause());
            if (current instanceof MessagingException mailException && mailException.getNextException() != null) {
                pending.addLast(mailException.getNextException());
            }
            for (Throwable suppressed : current.getSuppressed()) pending.addLast(suppressed);
        }
        return ordered;
    }

    /** Reads getReturnCode() if the (Angus/JavaMail) send-failed exception exposes it. */
    private static String reflectiveReturnCode(Throwable throwable) {
        try {
            java.lang.reflect.Method method = throwable.getClass().getMethod("getReturnCode");
            Object value = method.invoke(throwable);
            if (value instanceof Integer code && code > 0) return String.valueOf(code);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Not every mail exception carries a return code; absence is not an error.
        }
        return null;
    }

    /** Returns a value-free SMTP phase inferred from exception types and protocol wrapper classes. */
    public static String phase(Exception exception) {
        if (exception == null) return "UNKNOWN";
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> pending = new ArrayDeque<>();
        pending.add(exception);
        String best = "SMTP_TRANSPORT";
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 32) {
            Throwable current = pending.removeFirst();
            if (!seen.add(current)) continue;
            String type = current.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase(Locale.ROOT);
            if (type.contains("smtpaddressfailed")) return "RCPT_TO";
            if (type.contains("smtpsenderfailed")) return "MAIL_FROM";
            if (type.contains("smtpdata") || type.contains("smtpsendfailed")) return "DATA";
            if (current instanceof AuthenticationFailedException || current instanceof MailAuthenticationException
                    || type.contains("authentication")) best = "SMTP_AUTHENTICATION";
            else if (current instanceof SSLException || message.contains("handshake")
                    || message.contains("starttls") || message.contains("certificate")) best = "TLS_HANDSHAKE";
            else if (current instanceof UnknownHostException) best = "DNS_RESOLUTION";
            else if (current instanceof ConnectException || current instanceof SocketException) best = "TCP_CONNECTION";

            if (current.getCause() != null) pending.addLast(current.getCause());
            if (current instanceof MessagingException mailException
                    && mailException.getNextException() != null) pending.addLast(mailException.getNextException());
            for (Throwable suppressed : current.getSuppressed()) pending.addLast(suppressed);
        }
        return best;
    }

    /** A bounded chain of exception class names; never includes SMTP messages or credentials. */
    public static String safeClassChain(Exception exception) {
        if (exception == null) return "unknown";
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> pending = new ArrayDeque<>();
        pending.add(exception);
        StringBuilder result = new StringBuilder();
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 32) {
            Throwable current = pending.removeFirst();
            if (!seen.add(current)) continue;
            if (result.length() > 0) result.append(" <- ");
            result.append(current.getClass().getSimpleName());
            if (current.getCause() != null) pending.addLast(current.getCause());
            if (current instanceof MessagingException mailException
                    && mailException.getNextException() != null) pending.addLast(mailException.getNextException());
            for (Throwable suppressed : current.getSuppressed()) pending.addLast(suppressed);
        }
        return result.toString();
    }

    public static SmtpStatus classify(Exception exception) {
        if (exception == null) {
            return SmtpStatus.UNKNOWN_FAILURE;
        }

        boolean auth = false;
        boolean tls = false;
        boolean timeout = false;
        boolean connection = false;
        boolean sender = false;

        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> pending = new ArrayDeque<>();
        pending.add(exception);
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 32) {
            Throwable current = pending.removeFirst();
            if (!seen.add(current)) continue;
            String message = current.getMessage() == null
                    ? ""
                    : current.getMessage().toLowerCase(Locale.ROOT);

            if (current instanceof AuthenticationFailedException || current instanceof MailAuthenticationException) {
                auth = true;
            }
            if (current instanceof SocketTimeoutException || message.contains("timed out") || message.contains("timeout")) {
                timeout = true;
            }
            if (current instanceof SSLException
                    || message.contains("handshake")
                    || message.contains("starttls")
                    || message.contains("pkix")
                    || message.contains("certificate")
                    || (message.contains("ssl") && !message.contains("tlsv1.3 clock"))) {
                tls = true;
            }
            if (current instanceof UnknownHostException || current instanceof ConnectException
                    || (current instanceof SocketException && !(current instanceof SocketTimeoutException))
                    || message.contains("connection refused") || message.contains("could not connect")) {
                connection = true;
            }
            if (AUTH_CODE.matcher(message).matches()
                    || message.contains("authentication failed")
                    || message.contains("invalid username")
                    || message.contains("bad credentials")
                    || (message.contains("auth") && message.contains("required"))) {
                auth = true;
            }
            boolean senderPhrase = message.contains("sender address rejected")
                    || message.contains("from address rejected")
                    || message.contains("mail from")
                    || message.contains("5.1.")
                    || (message.contains("domain") && message.contains("from"));
            if (SENDER_CODE.matcher(message).matches() && senderPhrase || senderPhrase && message.contains("rejected")) {
                sender = true;
            }
            if (current instanceof MessagingException && message.contains("530") && message.contains("starttls")) {
                tls = true;
            }

            if (current.getCause() != null) pending.addLast(current.getCause());
            if (current instanceof MessagingException mailException
                    && mailException.getNextException() != null) {
                pending.addLast(mailException.getNextException());
            }
            for (Throwable suppressed : current.getSuppressed()) pending.addLast(suppressed);
        }

        if (tls) return SmtpStatus.TLS_FAILED;
        if (auth) return SmtpStatus.AUTH_FAILED;
        if (sender) return SmtpStatus.SENDER_FROM_MISMATCH;
        if (timeout) return SmtpStatus.TIMEOUT;
        if (connection) return SmtpStatus.CONNECTION_FAILED;
        return SmtpStatus.UNKNOWN_FAILURE;
    }
}
