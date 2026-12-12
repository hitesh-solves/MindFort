package com.mindfort.mindfort;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.entity.ExternalListSetting;
import com.mindfort.mindfort.entity.FocusSession;
import com.mindfort.mindfort.entity.UserPreferences;
import com.mindfort.mindfort.repository.AppUserRepository;
import com.mindfort.mindfort.repository.ExternalListSettingRepository;
import com.mindfort.mindfort.repository.FocusSessionRepository;
import com.mindfort.mindfort.repository.UserPreferencesRepository;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.EmailService;
import com.mindfort.mindfort.service.ExternalListService;
import com.mindfort.mindfort.service.FocusCleanupService;
import com.mindfort.mindfort.service.MindfortService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 1: additive enforcement contract and bypass fixes. No real mail or network. */
@SpringBootTest
class DeviceEnforcementFoundationTests {

    @Autowired private MindfortService service;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPreferencesRepository prefsRepository;
    @Autowired private FocusSessionRepository focusRepository;
    @Autowired private FocusCleanupService focusCleanupService;
    @Autowired private ExternalListService externalListService;
    @Autowired private ExternalListSettingRepository externalListSettingRepository;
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

    private void configureFriend(AppUser user) {
        // Friend mode now requires an actually-accepted partner invitation.
        AtomicReference<String> inviteLink = new AtomicReference<>();
        doAnswer(inv -> { inviteLink.set(inv.getArgument(2)); return true; })
                .when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
        String partnerEmail = "partner-" + System.nanoTime() + "@example.com";
        service.inviteFriend(user, partnerEmail);
        String link = inviteLink.get();
        int start = link.indexOf("token=") + "token=".length();
        int end = link.indexOf('&', start);
        service.respondEmailInvitePublic(link.substring(start, end < 0 ? link.length() : end), true);
    }

    private String requestApproval(AppUser user, String label) {
        AtomicReference<String> captured = new AtomicReference<>();
        doAnswer(invocation -> {
            captured.set(invocation.getArgument(3));
            return true;
        }).when(emailService).sendFriendApprovalEmail(anyString(), anyString(), anyString(), anyString());
        service.requestFriendApproval(user, label);
        return captured.get();
    }

    @Test
    void deviceRulesSnapshotIsVersionedAndExplicitAboutEnforcement() {
        AppUser user = createVerifiedUser("device-snapshot");
        Map<String, Object> first = service.getDeviceRules(user);

        assertEquals(1, first.get("contractVersion"));
        assertNotNull(first.get("version"));
        assertTrue(first.get("version") instanceof Number);
        assertEquals(true, ((Map<?, ?>) first.get("enforcement")).get("backendVerdictOnly"));
        assertEquals(true, ((Map<?, ?>) first.get("enforcement")).get("deviceEnforcementRequired"));
        assertNotNull(first.get("serverTimeZone"));
        assertNotNull(first.get("generatedAt"));

        @SuppressWarnings("unchecked")
        Map<String, Object> categories = (Map<String, Object>) first.get("categories");
        assertEquals(7, categories.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> adult = (Map<String, Object>) categories.get("adult");
        assertEquals(false, adult.get("builtInComplete"));
        assertTrue(((List<?>) adult.get("builtInDomains")).size() > 0);

        @SuppressWarnings("unchecked")
        Map<String, Object> external = (Map<String, Object>) first.get("externalLists");
        @SuppressWarnings("unchecked")
        List<Object> sources = (List<Object>) external.get("sources");
        assertEquals(5, sources.size());

        long before = ((Number) first.get("version")).longValue();
        service.addBlockRule(user, "block", "sites", "focus.example.com", "adult");
        Map<String, Object> second = service.getDeviceRules(user);
        long after = ((Number) second.get("version")).longValue();
        assertTrue(after > before);
        assertEquals(after, ((Number) service.getUserData(user).get("ruleVersion")).longValue());
        service.deleteAccount(user);
    }

    @Test
    @SuppressWarnings("unchecked")
    void clientDelayIsIgnoredAndServerDelayCannotBeCancelledEarly() {
        AppUser user = createVerifiedUser("delay-guard");
        try {
            service.saveUserData(user, Map.of("pending", Map.of(
                    "delay", Map.of("forged", System.currentTimeMillis() - 60_000L))));

            Map<String, Object> pending = (Map<String, Object>) service.getSettings(user).get("pending");
            Map<String, Object> delays = (Map<String, Object>) pending.get("delay");
            assertFalse(delays.containsKey("forged"));

            Map<String, Object> started = service.startDelay(user, "kid-mode");
            long unlockAt = ((Number) started.get("unlockAt")).longValue();
            assertTrue(unlockAt > System.currentTimeMillis());

            ApiException early = assertThrows(ApiException.class,
                    () -> service.cancelDelay(user, "kid-mode"));
            assertEquals(HttpStatus.BAD_REQUEST, early.getStatus());

            UserPreferences prefs = prefsRepository.findById(user.getId()).orElseThrow();
            assertTrue(prefs.getPendingDelayJson().contains("kid-mode"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void friendApprovalCodeIsHashedAndScopedToItsFeature() {
        AppUser user = createVerifiedUser("friend-hash");
        try {
            configureFriend(user);
            String code = requestApproval(user, "Turn off adult filter");

            UserPreferences prefs = prefsRepository.findById(user.getId()).orElseThrow();
            String stored = prefs.getPendingFriendJson();
            assertFalse(stored.contains(code));
            assertTrue(stored.startsWith("v2|"));

            ApiException wrongFeature = assertThrows(ApiException.class,
                    () -> service.verifyFriendApproval(user, code, "Turn off browser filter"));
            assertEquals(HttpStatus.BAD_REQUEST, wrongFeature.getStatus());

            Map<String, Object> approved = service.verifyFriendApproval(user, code, "Turn off adult filter");
            assertEquals(true, approved.get("approved"));
            assertNull(prefsRepository.findById(user.getId()).orElseThrow().getPendingFriendJson());
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void friendApproveCodeAttemptsAreLimited() {
        AppUser user = createVerifiedUser("friend-lock");
        try {
            configureFriend(user);
            String code = requestApproval(user, "Turn off adult filter");
            assertNotNull(code);

            for (int i = 0; i < 4; i++) {
                ApiException wrong = assertThrows(ApiException.class,
                        () -> service.verifyFriendApproval(user, "000000", null));
                assertEquals(HttpStatus.BAD_REQUEST, wrong.getStatus());
            }
            ApiException locked = assertThrows(ApiException.class,
                    () -> service.verifyFriendApproval(user, "000000", null));
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, locked.getStatus());

            ApiException stillLocked = assertThrows(ApiException.class,
                    () -> service.verifyFriendApproval(user, code, "Turn off adult filter"));
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, stillLocked.getStatus());
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void externalListEnablementIsPersisted() {
        Optional<ExternalListSetting> originalSetting = externalListSettingRepository.findById("oisd");
        @SuppressWarnings("unchecked")
        ConcurrentHashMap<String, Boolean> runtime =
                (ConcurrentHashMap<String, Boolean>) ReflectionTestUtils.getField(externalListService, "runtimeEnabled");
        Boolean originalRuntime = runtime == null ? null : runtime.get("oisd");
        try {
            externalListService.setEnabled("oisd", false);
            assertEquals(false, externalListSettingRepository.findById("oisd").orElseThrow().isEnabled());

            externalListService.setEnabled("oisd", true);
            assertEquals(true, externalListSettingRepository.findById("oisd").orElseThrow().isEnabled());

            externalListService.setEnabled("urlhaus", true);
            assertEquals(false, externalListSettingRepository.findById("urlhaus").orElseThrow().isEnabled());
        } finally {
            if (originalSetting.isPresent()) {
                externalListSettingRepository.save(originalSetting.get());
            } else if (externalListSettingRepository.existsById("oisd")) {
                externalListSettingRepository.deleteById("oisd");
            }
            if (runtime != null) {
                if (originalRuntime == null) runtime.remove("oisd");
                else runtime.put("oisd", originalRuntime);
            }
            if (externalListSettingRepository.existsById("urlhaus")) {
                externalListSettingRepository.deleteById("urlhaus");
            }
        }
    }

    @Test
    void expiredFocusSessionsAreMarkedInactive() {
        AppUser user = createVerifiedUser("focus-cleanup");
        try {
            service.startFocus(user, 25);
            FocusSession session = focusRepository.findByUserIdAndActiveTrue(user.getId()).getFirst();
            session.setEndTime(System.currentTimeMillis() - 1_000L);
            focusRepository.save(session);

            int expired = focusCleanupService.expireCompletedSessions();
            assertTrue(expired >= 1);
            assertNull(service.getActiveFocus(user));
            assertFalse(focusRepository.findById(session.getId()).orElseThrow().isActive());
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void deviceRulesEndpointRequiresAuthentication() throws Exception {
        AppUser user = createVerifiedUser("device-auth");
        try {
            mockMvc.perform(get("/api/device/rules"))
                    .andExpect(status().isUnauthorized());

            String token = (String) service.login(user.getEmail(), "SecurePass123!").get("token");
            mockMvc.perform(get("/api/device/rules")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.contractVersion").value(1))
                    .andExpect(jsonPath("$.version").isNumber())
                    .andExpect(jsonPath("$.enforcement.deviceEnforcementRequired").value(true));
        } finally {
            service.deleteAccount(user);
        }
    }
}
