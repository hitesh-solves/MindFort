package com.mindfort.mindfort.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;

import java.util.ArrayList;
import java.util.List;

/**
 * Central SMTP settings view. Values are never rendered in logs or API responses;
 * only the accepted environment variable names are reported when configuration is missing.
 */
@Component
public class SmtpConfiguration {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.host:}")
    private String host;

    @Value("${spring.mail.port:587}")
    private int port;

    @Value("${spring.mail.username:}")
    private String username;

    @Value("${spring.mail.password:}")
    private String password;

    @Value("${mindfort.mail.from:}")
    private String from;

    @Value("${mindfort.mail.from-name:MindFort}")
    private String fromName = "MindFort";

    @Value("${spring.mail.properties.mail.smtp.starttls.enable:true}")
    private boolean startTlsEnabled = true;

    @Value("${spring.mail.properties.mail.smtp.starttls.required:true}")
    private boolean startTlsRequired = true;

    @Value("${spring.mail.properties.mail.smtp.ssl.enable:false}")
    private boolean sslEnabled;

    public SmtpConfiguration(@Autowired(required = false) JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    @PostConstruct
    void configureMailSender() {
        if (mailSender instanceof org.springframework.mail.javamail.JavaMailSenderImpl impl) {
            String trimmedHost = getHost();
            if (!trimmedHost.isEmpty()) {
                impl.setHost(trimmedHost);
            }
            String trimmedUsername = getUsername();
            if (!trimmedUsername.isEmpty()) {
                impl.setUsername(trimmedUsername);
            }
            if ("smtp.gmail.com".equalsIgnoreCase(trimmedHost)) {
                impl.setPassword(normalizedPassword());
            }
            java.util.Properties properties = impl.getJavaMailProperties();
            if (port == 465) {
                properties.setProperty("mail.smtp.ssl.enable", "true");
                properties.setProperty("mail.smtp.starttls.enable", "false");
                properties.setProperty("mail.smtp.starttls.required", "false");
            } else if (port == 587) {
                properties.setProperty("mail.smtp.ssl.enable", "false");
                properties.setProperty("mail.smtp.starttls.enable", "true");
                properties.setProperty("mail.smtp.starttls.required", "true");
            } else if (sslEnabled) {
                properties.setProperty("mail.smtp.ssl.enable", "true");
                properties.setProperty("mail.smtp.starttls.enable", "false");
                properties.setProperty("mail.smtp.starttls.required", "false");
            }
            impl.setJavaMailProperties(properties);
        }
    }

    public boolean isMailSenderAvailable() {
        return mailSender != null;
    }

    public boolean isConfigured() {
        return mailSender != null && missingVariables().isEmpty();
    }

    public List<String> missingVariables() {
        List<String> missing = new ArrayList<>();
        if (isBlank(host)) {
            missing.add("SMTP_HOST or MAIL_HOST");
        }
        if (port <= 0 || port > 65535) {
            missing.add("SMTP_PORT or MAIL_PORT");
        }
        if (isBlank(username)) {
            missing.add("SMTP_USER or MAIL_USERNAME or MAIL_USER");
        }
        if (isBlank(password)) {
            missing.add("SMTP_PASS or MAIL_PASSWORD or MAIL_APP_PASSWORD");
        }
        if (isBlank(from)) {
            missing.add("MINDFORT_MAIL_FROM or MAIL_FROM");
        } else if (!isBlank(username) && !from.trim().equalsIgnoreCase(username.trim())) {
            missing.add("MINDFORT_MAIL_FROM must match SMTP_USER");
        }
        boolean implicitSsl = port == 465 || (port != 587 && sslEnabled);
        boolean startTls = port == 587 || (!implicitSsl && startTlsEnabled && startTlsRequired);
        if (!implicitSsl && !startTls) {
            missing.add("SMTP_STARTTLS_REQUIRED must be true");
        }
        return List.copyOf(missing);
    }

    public JavaMailSender getMailSender() {
        return mailSender;
    }

    public String getHost() {
        return host == null ? "" : host.trim();
    }

    public int getPort() {
        return port;
    }

    public String getUsername() {
        return username == null ? "" : username.trim();
    }

    String getPassword() {
        // Gmail displays app passwords in groups; IntelliJ preserves pasted
        // separators, while Gmail SMTP expects the contiguous credential.
        return "smtp.gmail.com".equalsIgnoreCase(getHost())
                ? normalizedPassword() : password;
    }

    public String getFrom() {
        return from == null ? "" : from.trim();
    }

    public String getFromName() {
        String value = fromName == null ? "" : fromName.trim();
        return value.isEmpty() ? "MindFort" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String normalizedPassword() {
        return password == null ? "" : password.replaceAll("\\s+", "");
    }
}
