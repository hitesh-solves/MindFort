package com.mindfort.mindfort.controller;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.MindfortService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final MindfortService service;

    public AuthController(MindfortService service) {
        this.service = service;
    }

    private AppUser requireUser(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof AppUser user)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        return user;
    }

    private Map<String, String> requireBody(Map<String, String> body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required.");
        }
        return body;
    }

    @PostMapping("/signup")
    public ResponseEntity<Map<String, Object>> signup(@RequestBody(required = false) Map<String, String> body) {
        Map<String, String> b = requireBody(body);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.signup(b.get("email"), b.get("password")));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) Map<String, String> body) {
        Map<String, String> b = requireBody(body);
        return ResponseEntity.ok(service.login(b.get("email"), b.get("password")));
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(Authentication auth) {
        return ResponseEntity.ok(service.sanitizeUser(requireUser(auth)));
    }

    @GetMapping("/otp-policy")
    public ResponseEntity<Map<String, Object>> otpPolicy() {
        return ResponseEntity.ok(service.otpPolicy());
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, Object>> forgotPassword(@RequestBody(required = false) Map<String, String> body) {
        Map<String, String> b = requireBody(body);
        return ResponseEntity.ok(service.forgotPassword(b.get("email")));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, Object>> resetPassword(@RequestBody(required = false) Map<String, String> body) {
        Map<String, String> b = requireBody(body);
        String password = b.containsKey("password") ? b.get("password") : b.get("newPassword");
        String confirm = b.containsKey("confirmPassword") ? b.get("confirmPassword") : b.get("confirm");
        String token = b.containsKey("token") ? b.get("token") : b.get("resetToken");
        return ResponseEntity.ok(service.resetPassword(b.get("email"), token, password, confirm));
    }

    @PostMapping("/send-otp")
    public ResponseEntity<Map<String, Object>> sendOtp(Authentication auth) {
        return ResponseEntity.ok(service.sendOtp(requireUser(auth)));
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<Map<String, Object>> verifyOtp(Authentication auth, @RequestBody(required = false) Map<String, String> body) {
        Map<String, String> b = requireBody(body);
        String code = b.getOrDefault("otp", b.get("code"));
        return ResponseEntity.ok(service.verifyOtp(requireUser(auth), code));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(Authentication auth) {
        String token = auth == null ? null : String.valueOf(auth.getCredentials());
        service.logout(token);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @DeleteMapping("/account")
    public ResponseEntity<Map<String, Object>> deleteAccount(Authentication auth) {
        service.deleteAccount(requireUser(auth));
        return ResponseEntity.ok(Map.of("deleted", true));
    }
}
