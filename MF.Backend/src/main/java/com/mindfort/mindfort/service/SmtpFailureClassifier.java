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

    private SmtpFailureClassifier() {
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
