package com.mindfort.mindfort.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Configuration
public class SecurityConfig {

    private static final List<String> DEFAULT_CORS_ORIGINS =
            List.of("http://localhost:*", "http://127.0.0.1:*");

    private final BearerTokenFilter bearerTokenFilter;

    @Value("${mindfort.cors.allowed-origins:http://localhost:*,http://127.0.0.1:*,chrome-extension://*,moz-extension://*}")
    private String allowedOrigins;

    @Value("${mindfort.public-base-url:http://localhost:8080}")
    private String publicBaseUrl;

    public SecurityConfig(BearerTokenFilter bearerTokenFilter) {
        this.bearerTokenFilter = bearerTokenFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    /**
     * Public, token-authorized endpoints that are reached from outside the dashboard:
     * the emailed accountability accept/reject links, signup/login, OTP and password
     * reset. They never rely on cookies (authentication is a Bearer token the caller
     * must already hold), so they may accept any origin WITHOUT credentials. This is
     * what lets an accountability partner open the emailed link and confirm from any
     * host without hitting "Invalid CORS request".
     */
    private static final Set<String> PUBLIC_CORS_PATHS = Set.of(
            "/api/health",
            "/api/auth/signup",
            "/api/auth/login",
            "/api/auth/otp-policy",
            "/api/auth/forgot-password",
            "/api/auth/reset-password",
            "/api/accountability/invite/info",
            "/api/accountability/invite/respond-public",
            "/api/accountability/invite/action",
            "/api/accountability/approve/info",
            "/api/accountability/approve",
            "/api/accountability/approve/action",
            "/api/device/pair/redeem"
    );

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        final CorsConfiguration strict = buildStrictCors();
        final CorsConfiguration open = buildPublicCors();
        // Resolve the CORS policy by exact request path instead of relying on pattern
        // specificity, so the public token endpoints always get the permissive policy
        // and every other /api/** call stays locked to the explicit configured origins.
        return request -> {
            String path = request.getRequestURI();
            String context = request.getContextPath();
            if (context != null && !context.isEmpty() && path.startsWith(context)) {
                path = path.substring(context.length());
            }
            if (!path.startsWith("/api/")) {
                return null;
            }
            return PUBLIC_CORS_PATHS.contains(path) ? open : strict;
        };
    }

    private CorsConfiguration buildStrictCors() {
        List<String> configured = allowedOrigins == null ? List.of() : Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .map(s -> s.replaceAll("/+$", ""))
                .filter(s -> !s.isEmpty())
                .toList();
        if (configured.stream().anyMatch(o -> "*".equals(o) || "**".equals(o))) {
            throw new IllegalStateException("Wildcard CORS origins are not allowed.");
        }
        Set<String> origins = new LinkedHashSet<>(configured.isEmpty() ? DEFAULT_CORS_ORIGINS : configured);
        String publicOrigin = extractOrigin(publicBaseUrl);
        if (publicOrigin != null) {
            origins.add(publicOrigin);
        }
        // A dashboard opened straight from disk (file://) reports the opaque origin
        // "null"; without it every authenticated call fails the preflight with
        // "Invalid CORS request". The API authenticates with Bearer tokens only (there
        // are no auth cookies), so accepting this origin cannot leak credentialed state.
        origins.add("null");

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(new ArrayList<>(origins));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Origin",
                "X-Requested-With", "Cache-Control", "If-None-Match"));
        config.setExposedHeaders(List.of("Content-Type"));
        // Credentials stay enabled together with explicit origin patterns (never a "*"
        // wildcard), so the dashboard and the extension can call the API with the
        // Authorization header without triggering a CORS preflight failure.
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        return config;
    }

    private static CorsConfiguration buildPublicCors() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Origin",
                "X-Requested-With", "Cache-Control"));
        config.setExposedHeaders(List.of("Content-Type"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);
        return config;
    }

    private static String extractOrigin(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return null;
            }
            int port = uri.getPort();
            return port > 0 ? scheme.toLowerCase() + "://" + host.toLowerCase() + ":" + port
                    : scheme.toLowerCase() + "://" + host.toLowerCase();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(Customizer.withDefaults())
            .csrf(csrf -> csrf.disable())
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
            .exceptionHandling(ex -> ex.authenticationEntryPoint((req, res, authEx) -> {
                res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                res.getWriter().write("{\"error\":\"Authentication required.\"}");
            }))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
                .requestMatchers(
                    "/", "/index.html", "/css/**", "/js/**", "/favicon.ico",
                    "/api/health", "/api/auth/signup", "/api/auth/login",
                    "/api/auth/otp-policy", "/api/auth/forgot-password", "/api/auth/reset-password",
                    "/api/accountability/approve/info", "/api/accountability/approve",
                    "/api/accountability/approve/action",
                    "/api/accountability/invite/info", "/api/accountability/invite/respond-public",
                    "/api/accountability/invite/action",
                    "/api/device/pair/redeem"
                ).permitAll()
                .requestMatchers("/h2-console/**").denyAll()
                .requestMatchers("/api/**").authenticated()
                .anyRequest().denyAll()
            )
            .addFilterBefore(bearerTokenFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
