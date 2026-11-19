package com.mindfort.mindfort.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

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

    public SmtpConfiguration(@Autowired(required = false) JavaMailSender mailSender) {
        this.mailSender = mailSender;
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
        }
        return List.copyOf(missing);
    }

    public JavaMailSender getMailSender() {
        return mailSender;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getUsername() {
        return username;
    }

    String getPassword() {
        return password;
    }

    public String getFrom() {
        return from;
    }

    public String getFromName() {
        String value = fromName == null ? "" : fromName.trim();
        return value.isEmpty() ? "MindFort" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
