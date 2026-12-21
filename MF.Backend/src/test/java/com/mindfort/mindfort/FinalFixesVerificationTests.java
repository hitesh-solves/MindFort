package com.mindfort.mindfort;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.entity.UserPreferences;
import com.mindfort.mindfort.repository.AppUserRepository;
import com.mindfort.mindfort.repository.UserPreferencesRepository;
import com.mindfort.mindfort.repository.UserSessionRepository;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.EmailService;
import com.mindfort.mindfort.service.MindfortService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;

@SpringBootTest
class FinalFixesVerificationTests {

    @Autowired private MindfortService service;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPreferencesRepository preferencesRepository;
    @Autowired private UserSessionRepository sessionRepository;

    @MockitoSpyBean private EmailService emailService;

    @BeforeEach
    void resetMailSpy() {
        reset(emailService);
    }

    private AppUser createVerifiedUser(String prefix) {
        String email = prefix + "-" + System.nanoTime() + "@example.com";
        AtomicReference<String> otp = new AtomicReference<>();
        doAnswer(inv -> { otp.set(inv.getArgument(1)); return true; })
                .when(emailService).sendOtpEmail(anyString(), anyString());
        service.signup(email, "SecurePass123!");
        AppUser user = userRepository.findByEmail(email).orElseThrow();
        service.verifyOtp(user, otp.get());
        return userRepository.findByEmail(email).orElseThrow();
    }

    private static String extractToken(String link) {
        int start = link.indexOf("token=") + "token=".length();
        int end = link.indexOf('&', start);
        return link.substring(start, end < 0 ? link.length() : end);
    }

    private String connectEmailPartner(AppUser user) {
        AtomicReference<String> inviteLink = new AtomicReference<>();
        doAnswer(inv -> { inviteLink.set(inv.getArgument(2)); return true; })
                .when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
        String partnerEmail = "partner-" + System.nanoTime() + "@gmail.com";
        service.inviteFriend(user, partnerEmail);
        service.respondEmailInvitePublic(extractToken(inviteLink.get()), true);
        return partnerEmail;
    }

    @SuppressWarnings("unchecked")
    private List<String> blockSites(AppUser user) {
        Map<String, Object> block = (Map<String, Object>) service.getLists(user).get("block");
        return (List<String>) block.get("sites");
    }

    @Test
    void pairingCodeCreatesSingleUseSessionAndRejectsReuse() {
        AppUser user = createVerifiedUser("pair-flow");
        try {
            Map<String, Object> created = service.createPairCode(user);
            String code = String.valueOf(created.get("code"));
            assertTrue(code.matches("^\\d{8}$"));
            assertEquals(300, created.get("expiresInSeconds"));

            Map<String, Object> redeemed = service.redeemPairCode(code);
            String token = String.valueOf(redeemed.get("token"));
            assertNotNull(token);
            assertTrue(sessionRepository.findById(token).isPresent());
            assertEquals(user.getEmail(), ((Map<?, ?>) redeemed.get("user")).get("email"));

            assertEquals(HttpStatus.GONE, assertThrows(ApiException.class,
                    () -> service.redeemPairCode(code)).getStatus());
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void logoutBlockedWithForbiddenWhenUninstallProtectionOnEvenIfEmailFails() {
        AppUser user = createVerifiedUser("logout-smtp-fail");
        try {
            connectEmailPartner(user);
            service.startUninstallProtection(user, 3);
            String token = String.valueOf(service.login(user.getEmail(), "SecurePass123!").get("token"));

            doReturn(false).when(emailService)
                    .sendApprovalRequestEmail(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());

            ApiException ex = assertThrows(ApiException.class, () -> service.logout(user, token, null));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
            assertTrue(ex.getMessage().contains("Uninstall Protection is enabled"));
            assertTrue(sessionRepository.findById(token).isPresent());

            // Disable protection (simulate expiry) -> logout succeeds normally
            UserPreferences prefs = preferencesRepository.findById(user.getId()).orElseThrow();
            prefs.setUninstallProtectionExpiresAt(java.time.Instant.now().minusSeconds(1));
            preferencesRepository.save(prefs);

            Map<String, Object> out = service.logout(user, token, null);
            assertEquals(true, out.get("loggedOut"));
            assertTrue(sessionRepository.findById(token).isEmpty());
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void keywordDeletionRestrictedWhenAccountabilityEnabledWithoutUninstallProtection() {
        AppUser user = createVerifiedUser("kw-accountability");
        try {
            service.addBlockRule(user, "block", "sites", "distraction", null);
            service.saveUserData(user, Map.of("partnerMode", "myself"));

            // Direct delete rejected in Myself mode even with Uninstall Protection OFF
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                    () -> service.removeBlockRule(user, "block", "sites", "distraction")).getStatus());
            assertTrue(blockSites(user).contains("distraction"));

            // Bulk save delete bypass rejected
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                    () -> service.saveUserData(user, Map.of("lists", Map.of(
                            "block", Map.of("apps", List.of(), "sites", List.of()),
                            "white", Map.of("apps", List.of(), "sites", List.of())
                    )))).getStatus());
            assertTrue(blockSites(user).contains("distraction"));

            // Status reports "myself"
            Map<String, Object> st = service.blocklistApprovalStatus(user, "block", "sites", "distraction");
            assertEquals("myself", st.get("mode"));
            String key = String.valueOf(st.get("featureKey"));

            // Complete Myself confirmation -> deletion succeeds
            Map<String, Object> started = service.startMyselfAction(user, key);
            Map<String, Object> confirmed = service.confirmMyselfAction(user, key, String.valueOf(started.get("phrase")));
            assertEquals(true, confirmed.get("ready"));
            service.removeBlockRule(user, "block", "sites", "distraction");
            assertFalse(blockSites(user).contains("distraction"));

            // Add rule again and test TimeDelay mode
            service.addBlockRule(user, "block", "sites", "casino", null);
            service.saveUserData(user, Map.of("partnerMode", "timedelay"));
            Map<String, Object> tdStatus = service.blocklistApprovalStatus(user, "block", "sites", "casino");
            assertEquals("timedelay", tdStatus.get("mode"));
            String tdKey = String.valueOf(tdStatus.get("featureKey"));

            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                    () -> service.removeBlockRule(user, "block", "sites", "casino")).getStatus());
            service.startDelay(user, tdKey);
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
                    () -> service.cancelDelay(user, tdKey)).getStatus());

            UserPreferences prefs = preferencesRepository.findById(user.getId()).orElseThrow();
            prefs.setPendingDelayJson("{\"" + tdKey + "\":" + (System.currentTimeMillis() - 1000) + "}");
            preferencesRepository.save(prefs);
            service.cancelDelay(user, tdKey);
            service.removeBlockRule(user, "block", "sites", "casino");
            assertFalse(blockSites(user).contains("casino"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void friendModeKeywordDeletionNeedsPartnerApprovalEvenWithoutUninstallProtection() {
        AppUser user = createVerifiedUser("kw-friend");
        try {
            connectEmailPartner(user);
            service.addBlockRule(user, "block", "sites", "gambling", null);

            AtomicReference<String> approvalLink = new AtomicReference<>();
            doAnswer(inv -> { approvalLink.set(inv.getArgument(3)); return true; })
                    .when(emailService).sendApprovalRequestEmail(anyString(), anyString(), anyString(),
                            anyString(), anyString(), anyString());

            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                    () -> service.removeBlockRule(user, "block", "sites", "gambling")).getStatus());
            assertTrue(blockSites(user).contains("gambling"));

            Map<String, Object> st = service.blocklistApprovalStatus(user, "block", "sites", "gambling");
            assertEquals("friend", st.get("mode"));
            assertEquals("pending", st.get("status"));

            service.respondToApproval(extractToken(approvalLink.get()), true);
            assertFalse(blockSites(user).contains("gambling"));
        } finally {
            service.deleteAccount(user);
        }
    }

    @Test
    void modeSwitchingEnforcesAuthorizationInBothDirectionsAndInviteDoesNotBypass() {
        AppUser user = createVerifiedUser("mode-guards");
        try {
            // Start in Myself mode
            service.saveUserData(user, Map.of("partnerMode", "myself"));

            // Sending an invite while in Myself mode MUST NOT silently switch to Friend mode
            AtomicReference<String> inviteLink = new AtomicReference<>();
            doAnswer(inv -> { inviteLink.set(inv.getArgument(2)); return true; })
                    .when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
            String partnerEmail = "partner-" + System.nanoTime() + "@gmail.com";
            Map<String, Object> inviteRes = service.inviteFriend(user, partnerEmail);
            assertEquals(false, inviteRes.get("modeChanged"));
            assertEquals("myself", service.getSettings(user).get("partnerMode"));

            // Partner accepting the invite MUST NOT silently overwrite Myself mode
            service.respondEmailInvitePublic(extractToken(inviteLink.get()), true);
            assertEquals("myself", service.getSettings(user).get("partnerMode"));

            // Switching Myself -> Friend via API without challenge MUST be blocked
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                    () -> service.saveUserData(user, Map.of("partnerMode", "friend", "partnerEmail", partnerEmail)))
                    .getStatus());
            assertEquals("myself", service.getSettings(user).get("partnerMode"));

            // Completing the Myself challenge allows Myself -> Friend
            Map<String, Object> ch = service.startMyselfChallenge(user, "partner");
            service.verifyMyselfChallenge(user, "partner", String.valueOf(ch.get("challenge")));
            service.saveUserData(user, Map.of("partnerMode", "friend", "partnerEmail", partnerEmail));
            assertEquals("friend", service.getSettings(user).get("partnerMode"));

            // Switching Friend -> TimeDelay with accepted partner requires partner approval
            AtomicReference<String> approvalLink = new AtomicReference<>();
            doAnswer(inv -> { approvalLink.set(inv.getArgument(3)); return true; })
                    .when(emailService).sendApprovalRequestEmail(anyString(), anyString(), anyString(),
                            anyString(), anyString(), anyString());
            assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                    () -> service.saveUserData(user, Map.of("partnerMode", "timedelay"))).getStatus());
            assertEquals("friend", service.getSettings(user).get("partnerMode"));

            // Pending approval blocks direct bypass
            assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                    () -> service.saveUserData(user, Map.of("partnerMode", "timedelay"))).getStatus());

            // Partner approves -> switches to TimeDelay and clears stale partner email
            service.respondToApproval(extractToken(approvalLink.get()), true);
            Map<String, Object> after = service.getSettings(user);
            assertEquals("timedelay", after.get("partnerMode"));
            assertEquals("", after.get("partnerEmail"));

            // Switching TimeDelay -> Myself without elapsed waiting period MUST be blocked
            assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                    () -> service.saveUserData(user, Map.of("partnerMode", "myself"))).getStatus());
            assertEquals("timedelay", service.getSettings(user).get("partnerMode"));
        } finally {
            service.deleteAccount(user);
        }
    }
}
