package com.mindfort.mindfort;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.entity.UserPreferences;
import com.mindfort.mindfort.repository.AppUserRepository;
import com.mindfort.mindfort.repository.UserPreferencesRepository;
import com.mindfort.mindfort.service.EmailService;
import com.mindfort.mindfort.service.ExternalListService;
import com.mindfort.mindfort.service.MindfortService;
import com.mindfort.mindfort.service.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Rule engine v2: precedence, v2 rule fields, feed-gated categories, config status. */
@SpringBootTest
class RuleEngineV2Tests {

    @Autowired private MindfortService service;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPreferencesRepository preferencesRepository;
    @Autowired private ExternalListService externalListService;
    @Autowired private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @MockitoSpyBean private EmailService emailService;

    @BeforeEach
    void resetSpy() {
        reset(emailService);
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void durationProtectionPersistsAndRejectsDirectProtectedToggleWrites() {
        AppUser user = createVerifiedUser("protection-lock");
        service.saveUserData(user, Map.of("toggles", Map.of("adult", true)));
        Map<String, Object> lock = service.startUninstallProtection(user, 3);
        assertEquals(true, lock.get("active"));
        assertEquals(true, lock.get("backendSettingsLocked"));
        assertEquals(false, lock.get("extensionRemovalEnforced"));

        Map<String, Object> reloaded = service.getSettings(user);
        assertEquals(true, ((Map<?, ?>) reloaded.get("uninstallProtection")).get("active"));
        ApiException rejected = assertThrows(ApiException.class,
                () -> service.saveUserData(user, Map.of("toggles", Map.of("adult", false))));
        assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, rejected.getStatus());
    }

    @Test
    void expiredProtectionIsClearedByBackendStatusRefresh() {
        AppUser user = createVerifiedUser("protection-expiry");
        service.startUninstallProtection(user, 1);
        UserPreferences preferences = preferencesRepository.findById(user.getId()).orElseThrow();
        preferences.setUninstallProtectionExpiresAt(Instant.now().minusSeconds(1));
        preferencesRepository.saveAndFlush(preferences);

        Map<String, Object> status = service.protectionStatus(user);
        assertEquals(false, status.get("active"));
        Map<String, Object> settings = service.getSettings(user);
        assertEquals(false, ((Map<?, ?>) settings.get("toggles")).get("uninstall"));
    }

    private AppUser createVerifiedUser(String prefix) {
        String email = prefix + "-" + System.nanoTime() + "@example.com";
        AtomicReference<String> capturedOtp = new AtomicReference<>();
        doAnswer(invocation -> {
            capturedOtp.set(invocation.getArgument(1));
            return true;
        }).when(emailService).sendOtpEmail(anyString(), anyString());
        service.signup(email, "SecurePass123!");
        AppUser user = userRepository.findByEmail(email).orElseThrow();
        service.verifyOtp(user, capturedOtp.get());
        return userRepository.findByEmail(email).orElseThrow();
    }

    @Test
    void precedenceIsWhitelistThenBlockThenCategoryThenAllow() {
        AppUser user = createVerifiedUser("precedence");
        try {
            service.addBlockRule(user, "block", "sites", "blocked.example.com", null);
            service.addBlockRule(user, "white", "sites", "whitelisted.example.com", null);
            service.addBlockRule(user, "block", "sites", "whitelisted.example.com", null);
            service.saveUserData(user, Map.of("toggles", Map.of("adult", true)));

            Map<String, Object> white = service.evaluateTarget(
                    user, "https://www.whitelisted.example.com/page", "site");
            assertEquals(false, white.get("blocked"));
            assertEquals("whitelisted_site", white.get("reason"));

            Map<String, Object> blocked = service.evaluateTarget(
                    user, "https://blocked.example.com/", "site");
            assertEquals(true, blocked.get("blocked"));
            assertEquals("blocklist_domain", blocked.get("reason"));

            Map<String, Object> category = service.evaluateTarget(
                    user, "https://pornhub.com/watch", "site");
            assertEquals(true, category.get("blocked"));
            assertEquals("category_adult", category.get("reason"));

            Map<String, Object> allowed = service.evaluateTarget(
                    user, "https://example.com/article", "site");
            assertEquals(false, allowed.get("blocked"));
            assertEquals("allowed", allowed.get("reason"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void disabledRulesAreSkippedAndExposedInRuleDetails() {
        AppUser user = createVerifiedUser("disabled-rule");
        try {
            service.addBlockRule(user, "block", "sites", "off.example.com", null,
                    Map.of("enabled", "false", "priority", "5"));

            Map<String, Object> verdict = service.evaluateTarget(
                    user, "https://off.example.com/", "site");
            assertEquals(false, verdict.get("blocked"));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> details =
                    (List<Map<String, Object>>) service.getDeviceRules(user).get("ruleDetails");
            assertEquals(1, details.size());
            assertEquals(false, details.getFirst().get("enabled"));
            assertEquals(5, details.getFirst().get("priority"));
            assertEquals("USER", details.getFirst().get("source"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void wholeWordKeywordOptionIsHonored() {
        AppUser user = createVerifiedUser("whole-word");
        try {
            service.addBlockRule(user, "block", "sites", "bet", null,
                    Map.of("matchWholeWord", "true"));

            Map<String, Object> exact = service.evaluateTarget(
                    user, "https://news.example.com/bet", "site");
            assertEquals(true, exact.get("blocked"));
            assertEquals("blocklist_keyword", exact.get("reason"));

            Map<String, Object> inside = service.evaluateTarget(
                    user, "https://news.example.com/betting-tips", "site");
            assertEquals(false, inside.get("blocked"));

            Map<String, Object> substring = service.evaluateTarget(
                    user, "https://alphabet.example.com/", "site");
            assertEquals(false, substring.get("blocked"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void lowerPriorityNumberWinsWhenSeveralRulesMatch() {
        AppUser user = createVerifiedUser("priority");
        try {
            service.addBlockRule(user, "block", "sites", "news", null,
                    Map.of("priority", "10"));
            service.addBlockRule(user, "block", "sites", "daily", null,
                    Map.of("priority", "5"));

            Map<String, Object> verdict = service.evaluateTarget(
                    user, "https://example.com/daily-news", "site");
            assertEquals(true, verdict.get("blocked"));
            assertEquals("daily", verdict.get("matchedRule"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void adultAndGamblingFeedsAreGatedByUserToggles() {
        AppUser user = createVerifiedUser("feed-toggles");
        @SuppressWarnings("unchecked")
        Map<String, Set<String>> adult =
                (Map<String, Set<String>>) ReflectionTestUtils.getField(externalListService, "adultDomains");
        @SuppressWarnings("unchecked")
        Map<String, Set<String>> gambling =
                (Map<String, Set<String>>) ReflectionTestUtils.getField(externalListService, "gamblingDomains");
        @SuppressWarnings("unchecked")
        Map<String, Boolean> runtimeEnabled =
                (Map<String, Boolean>) ReflectionTestUtils.getField(externalListService, "runtimeEnabled");
        Boolean previousPornEnabled = runtimeEnabled.put("sb-porn", true);
        boolean previousListsEnabled = (boolean) ReflectionTestUtils.getField(externalListService, "globalEnabled");
        ReflectionTestUtils.setField(externalListService, "globalEnabled", true);
        try {
            adult.put("sb-porn", Set.of("feed-adult.example.com"));
            gambling.put("sb-gambling", Set.of("feed-casino.example.com"));

            Map<String, Object> before = service.evaluateTarget(
                    user, "https://feed-adult.example.com/", "site");
            assertEquals(false, before.get("blocked"));
            Map<String, Object> beforeSnapshot = service.getDeviceRules(user);
            assertTrue(((Map<?, ?>) beforeSnapshot.get("feedRules")).isEmpty());

            service.saveUserData(user, Map.of("toggles", Map.of("adult", true, "gambling", true)));
            Map<?, ?> feedRules = (Map<?, ?>) service.getDeviceRules(user).get("feedRules");
            assertEquals(List.of("feed-adult.example.com"),
                    ((Map<?, ?>) feedRules.get("adult")).get("sb-porn"));

            Map<String, Object> adultHit = service.evaluateTarget(
                    user, "https://sub.feed-adult.example.com/x", "site");
            assertEquals(true, adultHit.get("blocked"));
            assertEquals("external_adult", adultHit.get("reason"));

            Map<String, Object> gamblingHit = service.evaluateTarget(
                    user, "https://feed-casino.example.com/", "site");
            assertEquals(true, gamblingHit.get("blocked"));
            assertEquals("external_gambling", gamblingHit.get("reason"));

            service.addBlockRule(user, "white", "sites", "feed-adult.example.com", null);
            Map<String, Object> whitelisted = service.evaluateTarget(
                    user, "https://feed-adult.example.com/", "site");
            assertEquals(false, whitelisted.get("blocked"));
            assertEquals("whitelisted_site", whitelisted.get("reason"));
        } finally {
            adult.clear();
            gambling.clear();
            if (previousPornEnabled == null) runtimeEnabled.remove("sb-porn");
            else runtimeEnabled.put("sb-porn", previousPornEnabled);
            ReflectionTestUtils.setField(externalListService, "globalEnabled", previousListsEnabled);
            service.deleteAccount(user);
        }
    }

    @Test
    void deviceRulesExposeRuleDetailsAndGamblingToggle() throws Exception {
        AppUser user = createVerifiedUser("device-details");
        try {
            service.addBlockRule(user, "block", "sites", "detail.example.com", "adult",
                    Map.of("matchWholeWord", "true", "priority", "42", "deviceScope", "browser"));

            String token = (String) service.login(user.getEmail(), "SecurePass123!").get("token");
            mockMvc.perform(get("/api/device/rules")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.toggles.gambling").exists())
                    .andExpect(jsonPath("$.ruleDetails[0].value").value("detail.example.com"))
                    .andExpect(jsonPath("$.ruleDetails[0].priority").value(42))
                    .andExpect(jsonPath("$.ruleDetails[0].matchWholeWord").value(true))
                    .andExpect(jsonPath("$.ruleDetails[0].deviceScope").value("browser"))
                    .andExpect(jsonPath("$.ruleDetails[0].source").value("USER"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void configStatusReportsComponentsWithoutSecrets() throws Exception {
        mockMvc.perform(get("/api/config/status"))
                .andExpect(status().isUnauthorized());

        AppUser user = createVerifiedUser("config-status");
        try {
            String token = (String) service.login(user.getEmail(), "SecurePass123!").get("token");
            mockMvc.perform(get("/api/config/status")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.smtp").exists())
                    .andExpect(jsonPath("$.gemini.configured").exists())
                    .andExpect(jsonPath("$.externalLists.sources").isArray());
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void bulkUserDataSavePreservesRuleV2Metadata() throws Exception {
        AppUser user = createVerifiedUser("bulkmeta");
        String token = (String) service.login(user.getEmail(), "SecurePass123!").get("token");

        service.addBlockRule(user, "block", "sites", "keepme.example.com", "adult",
                Map.of("enabled", "false", "priority", "7", "matchWholeWord", "true", "deviceScope", "browser"));

        // Dashboard bulk save round-trips the same value through lists.
        mockMvc.perform(put("/api/user/data").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lists\":{\"block\":{\"apps\":[],\"sites\":[\"keepme.example.com\"]},\"white\":{\"apps\":[],\"sites\":[]}}}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/user/data").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ruleDetails[0].value").value("keepme.example.com"))
                .andExpect(jsonPath("$.ruleDetails[0].enabled").value(false))
                .andExpect(jsonPath("$.ruleDetails[0].priority").value(7))
                .andExpect(jsonPath("$.ruleDetails[0].matchWholeWord").value(true))
                .andExpect(jsonPath("$.ruleDetails[0].deviceScope").value("browser"));
    }
}
