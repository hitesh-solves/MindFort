package com.mindfort.mindfort.service;

import com.mindfort.mindfort.entity.*;
import com.mindfort.mindfort.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class MindfortService {

    private static final Logger log = LoggerFactory.getLogger(MindfortService.class);

    private static final Pattern EMAIL_RE = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final Pattern TIME_RE = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final Set<String> VALID_TOGGLES = Set.of(
            "adult", "media", "shorts", "wachan", "tgsearch", "gambling",
            "uninstall"
    );
    private static final List<String> CATEGORY_ORDER = List.of(
            "adult", "media", "shorts", "wachan", "tgsearch", "gambling",
            "uninstall"
    );
    private static final Set<String> VALID_PARTNER_MODES = Set.of("", "friend", "myself", "timedelay");
    private static final Set<String> VALID_DAYS = Set.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
    private static final Set<String> VALID_DEVICE_SCOPES = Set.of("all", "android", "windows", "browser");
    private static final long DELAY_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_FRIEND_ATTEMPTS = 5;
    private static final long FRIEND_LOCK_MINUTES = 15;
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final int MAX_LIST_ITEMS = 200;
    private static final int MAX_LABEL_LENGTH = 80;
    private static final int MAX_FEATURE_KEY_LENGTH = 80;
    private static final int MAX_TARGET_LENGTH = 500;

    /** Single outstanding request key for "remove my Accountability Partner". */
    private static final String PARTNER_REMOVE_KEY = "partner:remove";
    /** Single outstanding request key for an accountability-mode change. */
    private static final String MODE_SWITCH_KEY = "partner:mode";
    /** Myself-confirmation action key required before Friend -> Myself. */
    private static final String MODE_TO_MYSELF_KEY = "partner:mode:myself";
    /** Feature key used by the uninstall-protection disable flow. */
    private static final String UNINSTALL_KEY = "uninstall";
    private static final int DEFAULT_UNINSTALL_WAIT_MINUTES = 1440;
    private static final int MAX_UNINSTALL_WAIT_MINUTES = 10080; // 7 days
    private static final int SELF_CHALLENGE_LENGTH = 32;
    private static final long SELF_CHALLENGE_TTL_MS = 15L * 60 * 1000;
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz";

    /**
     * Expanded vocabulary pools for the randomised "Myself" confirmation phrase.
     * Multiple templates + large word pools prevent repetitive or predictable phrases.
     */
    private static final String[] CONFIRM_WORDS = {
            "anchor", "amber", "arbor", "aspen", "atlas", "aurora", "basalt", "beacon",
            "bison", "bloom", "bramble", "breeze", "cactus", "canyon", "cedar", "cinder",
            "citadel", "clover", "comet", "copper", "coral", "cove", "crater", "dawn",
            "delta", "drift", "dune", "ember", "falcon", "ferry", "flint", "forge",
            "frost", "garnet", "glacier", "granite", "grove", "harbor", "harvest", "heron",
            "hollow", "indigo", "ivory", "jasmine", "juniper", "kestrel", "lantern", "ledge",
            "linden", "lumen", "malachite", "maple", "marble", "meadow", "mesa", "moss",
            "nimbus", "nomad", "oasis", "onyx", "orbit", "osprey", "pebble", "pelican",
            "pine", "prism", "quarry", "quartz", "raven", "reef", "ridge", "river",
            "saffron", "sage", "sapphire", "shale", "sierra", "slate", "sonnet", "spruce",
            "summit", "talon", "thistle", "timber", "topaz", "tundra", "valley", "vertex",
            "willow", "zenith", "zephyr", "acorn", "alder", "anvil", "archway", "banyan",
            "bastion", "boulder", "brook", "canopy", "cascade", "cavern", "chisel", "cliff",
            "compass", "crest", "cypress", "dagger", "dusk", "estuary", "fable", "fjord",
            "fountain", "gale", "geyser", "gorge", "horizon", "island", "kelp", "lagoon",
            "laurel", "lichen", "lighthouse", "monolith", "moraine", "nebula", "orchard",
            "outpost", "palisade", "parapet", "peninsula", "pinnacle", "plateau", "portico"
    };

    private static final String[] CONFIRM_ADJECTIVES = {
            "steady", "clear", "calm", "bold", "firm", "bright", "silent", "patient",
            "focused", "guarded", "resolute", "mindful", "grounded", "honest", "watchful",
            "anchored", "balanced", "deliberate", "vigilant", "unshaken", "alert", "strong",
            "quiet", "decisive", "present", "careful", "disciplined", "constant", "lucid"
    };

    private static final String[] CONFIRM_VERBS = {
            "protect", "guard", "keep", "hold", "verify", "confirm", "honor", "defend",
            "anchor", "preserve", "sustain", "uphold", "choose", "commit", "pause"
    };

    // Best-effort domain list only. It is not exhaustive and is not a substitute for
    // DNS-level filtering or a dedicated content-control service.
    private static final List<String> ADULT_DOMAINS = List.of(
            "pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com",
            "youporn.com", "tube8.com", "spankbang.com", "beeg.com", "chaturbate.com",
            "livejasmin.com", "bongacams.com"
    );

    private static final Map<String, List<String>> CATEGORY_DOMAINS = Map.of(
            "adult", ADULT_DOMAINS,
            "shorts", List.of("youtube.com/shorts"),
            "wachan", List.of("whatsapp.com/channel"),
            // Telegram search is guarded by a narrow extension content script.
            // No Telegram host is a DNR category block: chats and conversations stay reachable.
            "tgsearch", List.of(),
            "media", List.of(
                    "images.google.com", "bing.com/images", "bing.com/videos",
                    "images.search.yahoo.com", "video.search.yahoo.com"
            )
    );

    private final AppUserRepository userRepo;
    private final UserSessionRepository sessionRepo;
    private final EmailOtpRepository otpRepo;
    private final PasswordResetTokenRepository resetRepo;
    private final UserPreferencesRepository prefsRepo;
    private final BlockRuleRepository ruleRepo;
    private final BlockingScheduleRepository scheduleRepo;
    private final FocusSessionRepository focusRepo;
    private final FriendInvitationRepository friendRepo;
    private final ApprovalRequestRepository approvalRepo;
    private final EmailInvitationRepository emailInviteRepo;
    private final ProtectedActionStateRepository protectedActionRepo;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final ExternalListService externalListService;
    private final PlatformTransactionManager transactionManager;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Object[]> myselfChallenges = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> myselfGrants = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, long[]> pairCodes = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String> pairUsers = new java.util.concurrent.ConcurrentHashMap<>();

    @Value("${mindfort.otp.expiry-minutes:15}")
    private long otpExpiryMinutes = 15;

    @Value("${mindfort.otp.resend-cooldown-seconds:60}")
    private long otpResendCooldownSeconds = 60;

    @Value("${mindfort.otp.request-window-minutes:15}")
    private long otpRequestWindowMinutes = 15;

    @Value("${mindfort.otp.max-requests-per-window:5}")
    private long otpMaxRequestsPerWindow = 5;

    @Value("${mindfort.otp.max-attempts:5}")
    private long otpMaxAttempts = 5;

    @Value("${mindfort.otp.lock-minutes:15}")
    private long otpLockMinutes = 15;

    @Value("${mindfort.reset.expiry-minutes:15}")
    private long resetExpiryMinutes = 15;

    @Value("${mindfort.reset.resend-cooldown-seconds:60}")
    private long resetResendCooldownSeconds = 60;

    @Value("${mindfort.reset.request-window-minutes:15}")
    private long resetRequestWindowMinutes = 15;

    @Value("${mindfort.reset.max-requests-per-window:5}")
    private long resetMaxRequestsPerWindow = 5;

    @Value("${mindfort.reset.max-attempts:5}")
    private long resetMaxAttempts = 5;

    @Value("${mindfort.reset.lock-minutes:15}")
    private long resetLockMinutes = 15;

    @Value("${mindfort.approval.expiry-hours:24}")
    private long approvalExpiryHours = 24;

    @Value("${mindfort.approval.max-pending:5}")
    private long approvalMaxPending = 5;

    @Value("${mindfort.approval.request-window-minutes:15}")
    private long approvalRequestWindowMinutes = 15;

    @Value("${mindfort.approval.max-requests-per-window:20}")
    private long approvalMaxRequestsPerWindow = 20;

    @Value("${mindfort.public-base-url:http://localhost:8080}")
    private String publicBaseUrl = "http://localhost:8080";

    public MindfortService(
            AppUserRepository userRepo,
            UserSessionRepository sessionRepo,
            EmailOtpRepository otpRepo,
            PasswordResetTokenRepository resetRepo,
            UserPreferencesRepository prefsRepo,
            BlockRuleRepository ruleRepo,
            BlockingScheduleRepository scheduleRepo,
            FocusSessionRepository focusRepo,
            FriendInvitationRepository friendRepo,
            ApprovalRequestRepository approvalRepo,
            EmailInvitationRepository emailInviteRepo,
            ProtectedActionStateRepository protectedActionRepo,
            PasswordEncoder passwordEncoder,
            EmailService emailService,
            ExternalListService externalListService,
            PlatformTransactionManager transactionManager
    ) {
        this.userRepo = userRepo;
        this.sessionRepo = sessionRepo;
        this.otpRepo = otpRepo;
        this.resetRepo = resetRepo;
        this.prefsRepo = prefsRepo;
        this.ruleRepo = ruleRepo;
        this.scheduleRepo = scheduleRepo;
        this.focusRepo = focusRepo;
        this.friendRepo = friendRepo;
        this.approvalRepo = approvalRepo;
        this.emailInviteRepo = emailInviteRepo;
        this.protectedActionRepo = protectedActionRepo;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.externalListService = externalListService;
        this.transactionManager = transactionManager;
    }

    // ---------- Auth & OTP ----------

    public Map<String, Object> signup(String rawEmail, String password) {
        String email = normalizeEmail(rawEmail);
        validateEmail(email);
        if (password == null || password.length() < 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Password must be at least 8 characters.");
        }
        if (password.length() > MAX_PASSWORD_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Password must be at most 128 characters.");
        }
        if (userRepo.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "An account with this email already exists.");
        }

        final String encodedPassword = passwordEncoder.encode(password);
        record SignupTxResult(AppUser user, String otp, String token) {}
        SignupTxResult txResult = new TransactionTemplate(transactionManager).execute(status -> {
            AppUser user = new AppUser();
            user.setEmail(email);
            user.setPasswordHash(encodedPassword);
            user.setEmailVerified(false);
            user = userRepo.save(user);

            UserPreferences prefs = new UserPreferences();
            prefs.setUser(user);
            prefsRepo.save(prefs);

            // Connect any accountability invitations this email already accepted
            // anonymously via the emailed token link (same partner wiring as
            // decideEmailInvite, deferred until the account exists).
            for (EmailInvitation inv : emailInviteRepo
                    .findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(email)) {
                if (inv.getStatus() == EmailInvitation.Status.ACCEPTED
                        && !inv.getInviter().getId().equals(user.getId())) {
                    configurePartner(user, inv.getInviter().getEmail());
                    configurePartner(inv.getInviter(), user.getEmail());
                }
            }

            String otp = issueOtp(email, false);
            String token = createSession(user);
            return new SignupTxResult(user, otp, token);
        });

        // Report the SMTP configuration state exactly like forgotPassword() does, so the
        // client never tells the user to read a verification code that was never sent.
        boolean smtpConfigured = emailService.isSmtpConfigured();
        boolean mailed = emailService.sendOtpEmail(email, txResult.otp());
        if (!mailed) {
            clearOtpCooldown(email, null);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("token", txResult.token());
        res.put("user", sanitizeUser(txResult.user()));
        res.put("verificationRequired", !txResult.user().isEmailVerified());
        res.put("otpSent", mailed);
        res.put("deliveryConfigured", smtpConfigured);
        res.put("otpPolicy", otpPolicy());
        res.put("cooldownUntil", mailed ? otpCooldownUntil(Instant.now()) : 0L);
        if (!mailed) {
            res.put("emailFailure", emailService.lastDeliveryStatus().name());
            res.put("emailFailureClass", emailService.lastDeliveryErrorClass());
            res.put("message", smtpConfigured
                    ? "Account created, but the verification email to " + email
                      + " could not be sent (the mail server rejected it). Use Resend OTP to try again."
                    : "Account created, but email delivery is not configured, so the verification code "
                      + "could not be sent to " + email + ". Ask the administrator to configure SMTP.");
        }
        return res;
    }

    @Transactional
    public Map<String, Object> login(String rawEmail, String password) {
        String email = normalizeEmail(rawEmail);
        validateEmail(email);
        if (password == null || password.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter your password.");
        }

        AppUser user = findUserByEmail(email)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Incorrect email or password."));

        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Incorrect email or password.");
        }

        String token = createSession(user);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("token", token);
        res.put("user", sanitizeUser(user));
        res.put("verificationRequired", !user.isEmailVerified());
        return res;
    }

    public Map<String, Object> sanitizeUser(AppUser user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", user.getId());
        m.put("email", user.getEmail());
        m.put("emailVerified", user.isEmailVerified());
        m.put("created", user.getCreatedAt().toString());
        return m;
    }

    public Map<String, Object> sendOtp(AppUser user) {
        String email = normalizeEmail(user.getEmail());
        Instant previousLastSentAt = findOtpByEmail(email).map(EmailOtp::getLastSentAt).orElse(null);
        String otp = new TransactionTemplate(transactionManager).execute(status -> issueOtp(email, true));
        boolean smtpConfigured = emailService.isSmtpConfigured();
        boolean mailed = emailService.sendOtpEmail(email, otp);
        if (!mailed) {
            clearOtpCooldown(email, previousLastSentAt);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("sent", mailed);
        res.put("deliveryConfigured", smtpConfigured);
        res.put("otpPolicy", otpPolicy());
        res.put("cooldownUntil", mailed ? otpCooldownUntil(Instant.now()) : 0L);
        if (!mailed) {
            res.put("emailFailure", emailService.lastDeliveryStatus().name());
            res.put("emailFailureClass", emailService.lastDeliveryErrorClass());
        }
        res.put("message", mailed
                ? "Verification code sent to " + email + "."
                : smtpConfigured
                        ? "The verification email to " + email + " could not be sent. Try again."
                        : "Email delivery is not configured, so the verification code could not be sent to "
                          + email + ".");
        return res;
    }

    // No surrounding transaction: failed attempts and expiry cleanup must persist
    // even though the method throws an ApiException to the caller.
    public Map<String, Object> verifyOtp(AppUser user, String code) {
        Instant now = Instant.now();
        String email = normalizeEmail(user.getEmail());
        EmailOtp record = findOtpByEmail(email)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Verification code is missing or expired. Request a new one."));

        if (record.getLockedUntil() != null && record.getLockedUntil().isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many incorrect attempts. Verification is temporarily locked.");
        }
        if (record.getExpiresAt() == null || !record.getExpiresAt().isAfter(now)) {
            otpRepo.delete(record);
            throw new ApiException(HttpStatus.BAD_REQUEST, "Verification code is missing or expired. Request a new one.");
        }

        String trimmed = code == null ? "" : code.trim();
        boolean validFormat = trimmed.matches("^\\d{6}$");
        boolean matches = validFormat && passwordEncoder.matches(trimmed, record.getCodeHash());
        if (!matches) {
            long attempts = (record.getAttemptCount() == null ? 0 : record.getAttemptCount()) + 1L;
            record.setAttemptCount((int) Math.min(attempts, Integer.MAX_VALUE));
            if (attempts >= Math.max(1, otpMaxAttempts)) {
                record.setLockedUntil(now.plus(Math.max(1, otpLockMinutes), ChronoUnit.MINUTES));
                otpRepo.save(record);
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many incorrect attempts. Verification is temporarily locked.");
            }
            otpRepo.save(record);
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    validFormat ? "Incorrect verification code." : "Enter the 6-digit verification code.");
        }

        AppUser managed = userRepo.findById(user.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found."));
        managed.setEmailVerified(true);
        userRepo.save(managed);
        otpRepo.delete(record);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("verified", true);
        res.put("user", sanitizeUser(managed));
        return res;
    }

    public Map<String, Object> otpPolicy() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("expiryMinutes", Math.max(1, otpExpiryMinutes));
        res.put("resendCooldownSeconds", Math.max(0, otpResendCooldownSeconds));
        res.put("requestWindowMinutes", Math.max(1, otpRequestWindowMinutes));
        res.put("maxRequestsPerWindow", Math.max(1, otpMaxRequestsPerWindow));
        res.put("maxAttempts", Math.max(1, otpMaxAttempts));
        res.put("lockMinutes", Math.max(1, otpLockMinutes));
        return res;
    }

    public Map<String, Object> forgotPassword(String rawEmail) {
        Map<String, Object> res = new LinkedHashMap<>();
        if (!emailService.isSmtpConfigured()) {
            res.put("deliveryConfigured", false);
            res.put("emailFailure", SmtpStatus.NOT_CONFIGURED.name());
            res.put("message", "Email delivery is not configured. Ask the administrator to configure SMTP before requesting a password reset.");
            return res;
        }
        res.put("deliveryConfigured", true);
        res.put("message", "If an account exists for that email, check your inbox for password reset instructions.");

        String email = normalizeEmail(rawEmail);
        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH || !EMAIL_RE.matcher(email).matches()) {
            return res;
        }

        Instant now = Instant.now();
        PasswordResetToken rec = resetRepo.findByEmail(email)
                .or(() -> resetRepo.findByEmailIgnoreCase(email))
                .orElseGet(PasswordResetToken::new);
        boolean existing = rec.getEmail() != null;
        Instant previousLastSentAt = rec.getLastSentAt();
        if (existing) {
            enforceResetRequestLimits(rec, now);
        }

        Optional<AppUser> found = findUserByEmail(email);
        if (found.isEmpty()) {
            return res;
        }

        String token = generateResetToken();
        rec.setEmail(email);
        rec.setUserId(found.get().getId());
        rec.setTokenHash(hashResetToken(token));
        rec.setExpiresAt(now.plus(Math.max(1, resetExpiryMinutes), ChronoUnit.MINUTES));
        rec.setLastSentAt(now);
        rec.setAttemptCount(0);
        rec.setLockedUntil(null);
        if (!existing || rec.getWindowStartedAt() == null) {
            rec.setWindowStartedAt(now);
            rec.setRequestCount(1);
        } else {
            rec.setRequestCount((rec.getRequestCount() == null ? 0 : rec.getRequestCount()) + 1);
        }
        resetRepo.save(rec);

        boolean sent = emailService.sendPasswordResetEmail(email, token, resetExpiryMinutes);
        if (!sent) {
            res.put("emailFailure", emailService.lastDeliveryStatus().name());
            // Keep the rate-limit counters, invalidate the undelivered token, and do not
            // block an immediate retry on transient SMTP failure.
            rec.setTokenHash(null);
            rec.setUserId(null);
            rec.setExpiresAt(null);
            rec.setLastSentAt(previousLastSentAt);
            resetRepo.save(rec);
        }
        return res;
    }

    public Map<String, Object> resetPassword(String rawEmail, String rawToken, String password, String confirmPassword) {
        validateNewPassword(password, confirmPassword);
        String email = normalizeEmail(rawEmail);
        validateEmail(email);
        String token = rawToken == null ? "" : rawToken.trim();
        if (token.isEmpty() || token.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter the reset token from your email.");
        }

        Instant now = Instant.now();
        PasswordResetToken rec = resetRepo.findByEmail(email)
                .or(() -> resetRepo.findByEmailIgnoreCase(email))
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "Reset token is invalid or has expired. Request a new one."));

        if (rec.getLockedUntil() != null && rec.getLockedUntil().isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many incorrect reset attempts. Password reset is temporarily locked.");
        }
        if (rec.getExpiresAt() == null || !rec.getExpiresAt().isAfter(now)
                || rec.getTokenHash() == null || rec.getUserId() == null) {
            resetRepo.delete(rec);
            throw new ApiException(HttpStatus.BAD_REQUEST, "Reset token has expired. Request a new one.");
        }

        String providedHash = hashResetToken(token);
        if (!MessageDigest.isEqual(rec.getTokenHash().getBytes(StandardCharsets.UTF_8),
                providedHash.getBytes(StandardCharsets.UTF_8))) {
            long attempts = (rec.getAttemptCount() == null ? 0L : rec.getAttemptCount()) + 1L;
            rec.setAttemptCount((int) Math.min(attempts, Integer.MAX_VALUE));
            if (attempts >= Math.max(1, resetMaxAttempts)) {
                rec.setLockedUntil(now.plus(Math.max(1, resetLockMinutes), ChronoUnit.MINUTES));
                resetRepo.save(rec);
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many incorrect reset attempts. Password reset is temporarily locked.");
            }
            resetRepo.save(rec);
            throw new ApiException(HttpStatus.BAD_REQUEST, "Incorrect reset token.");
        }

        final String resetEmail = rec.getEmail();
        final String resetUserId = rec.getUserId();
        final String newPasswordHash = passwordEncoder.encode(password);
        new TransactionTemplate(transactionManager).execute(status -> {
            AppUser managed = userRepo.findById(resetUserId)
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                            "Reset token is invalid or has expired. Request a new one."));
            managed.setPasswordHash(newPasswordHash);
            userRepo.save(managed);
            sessionRepo.deleteByUserId(resetUserId);
            resetRepo.deleteByEmail(resetEmail);
            return null;
        });

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("reset", true);
        res.put("message", "Password updated. Log in with your new password.");
        return res;
    }

    @Transactional
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        Optional<UserSession> sess = sessionRepo.findByTokenAndExpiresAtAfter(token, Instant.now());
        if (sess.isEmpty()) {
            sessionRepo.deleteById(token);
            return;
        }
        logout(sess.get().getUser(), token, null);
    }

    @Transactional
    public Map<String, Object> logout(AppUser user, String token, String baseUrlOverride) {
        if (token == null || token.isBlank()) {
            return Map.of("ok", true, "loggedOut", true);
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        if (!isProtectionLocked(prefs)) {
            sessionRepo.deleteById(token);
            return Map.of("ok", true, "loggedOut", true);
        }

        String sessionHash = sha256Hex(token);
        String featureKey = logoutFeatureKey(sessionHash);
        String mode = effectiveDisableMode(prefs);
        if ("friend".equals(mode)) {
            boolean duplicate = false;
            boolean mailFailed = false;
            try {
                Map<String, Object> approval = createApprovalInNewTx(user,
                        "Log out of your MindFort session",
                        featureKey, ApprovalRequest.Action.LOGOUT, sessionHash, "session", baseUrlOverride);
                duplicate = Boolean.TRUE.equals(approval.get("duplicate"));
            } catch (ApiException ex) {
                mailFailed = true;
                log.warn("[MindFort Logout] blocked while protection active; approval request failed: {}", ex.getMessage());
            }
            String msg;
            if (mailFailed) {
                msg = "Uninstall Protection is enabled. You cannot log out directly. "
                        + "Disable Uninstall Protection first through the authorised process "
                        + "(partner approval could not be sent right now).";
            } else if (duplicate) {
                msg = "Uninstall Protection is enabled. You cannot log out directly. "
                        + "Disable Uninstall Protection first through the authorised process, or wait for your Accountability Partner to approve. An approval request is already pending.";
            } else {
                msg = "Uninstall Protection is enabled. You cannot log out directly. "
                        + "Disable Uninstall Protection first through the authorised process, or have your Accountability Partner approve this logout request.";
            }
            throw new ApiException(HttpStatus.FORBIDDEN, msg);
        }

        // Myself mode: require exact confirmation + server-side waiting period.
        if (tryConsumeReadyMyselfAction(user, featureKey)) {
            sessionRepo.deleteById(token);
            return Map.of("ok", true, "loggedOut", true);
        }
        throw new ApiException(HttpStatus.FORBIDDEN,
                "Uninstall Protection is enabled. You cannot log out directly. "
                        + "Disable Uninstall Protection first through the authorised process, or complete the Myself confirmation and waiting period before logging out.");
    }

    @Transactional
    public Map<String, Object> logoutStatus(AppUser user, String token) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        boolean locked = isProtectionLocked(prefs);
        String mode = effectiveDisableMode(prefs);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("protectionActive", locked);
        res.put("mode", mode);
        res.put("serverNowMillis", System.currentTimeMillis());
        if (!locked || token == null || token.isBlank()) {
            res.put("status", "none");
            res.put("pending", false);
            res.put("loggedOut", token != null && !token.isBlank() && sessionRepo.findById(token).isEmpty());
            return res;
        }
        if (sessionRepo.findById(token).isEmpty()) {
            res.put("status", "executed");
            res.put("pending", false);
            res.put("loggedOut", true);
            return res;
        }
        String featureKey = logoutFeatureKey(sha256Hex(token));
        if ("friend".equals(mode)) {
            res.putAll(approvalStatus(user, featureKey));
            res.put("pending", "pending".equals(res.get("status")));
            res.put("waitMinutes", effectiveFriendWaitMinutes(prefs));
            res.put("loggedOut", "executed".equals(res.get("rawStatus")) && sessionRepo.findById(token).isEmpty());
        } else {
            res.putAll(myselfActionStatus(user, prefs, featureKey));
            res.put("loggedOut", false);
        }
        return res;
    }

    @Transactional
    public Map<String, Object> startLogout(AppUser user, String token, String baseUrlOverride) {
        if (token == null || token.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        if (!isProtectionLocked(prefs)) {
            sessionRepo.deleteById(token);
            return Map.of("ok", true, "loggedOut", true, "protectionActive", false);
        }
        String sessionHash = sha256Hex(token);
        String featureKey = logoutFeatureKey(sessionHash);
        String mode = effectiveDisableMode(prefs);
        if ("friend".equals(mode)) {
            Map<String, Object> res = new LinkedHashMap<>(requestApproval(user,
                    "Log out of your MindFort session",
                    featureKey, ApprovalRequest.Action.LOGOUT, sessionHash, "session", baseUrlOverride));
            res.put("mode", "friend");
            res.put("loggedOut", false);
            res.put("protectionActive", true);
            return res;
        }
        Map<String, Object> res = new LinkedHashMap<>(startMyselfAction(user, prefs, featureKey));
        res.put("mode", "myself");
        res.put("loggedOut", false);
        res.put("protectionActive", true);
        return res;
    }

    @Transactional
    public Map<String, Object> confirmLogout(AppUser user, String token, String phrase) {
        if (token == null || token.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        if (!isProtectionLocked(prefs)) {
            sessionRepo.deleteById(token);
            return Map.of("confirmed", true, "loggedOut", true);
        }
        if (!"myself".equals(effectiveDisableMode(prefs))) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Your Accountability Partner must approve before you can log out.");
        }
        String featureKey = logoutFeatureKey(sha256Hex(token));
        Map<String, Object> out = confirmMyselfAction(user, prefs, featureKey, phrase, true);
        if (Boolean.TRUE.equals(out.get("ready"))) {
            sessionRepo.deleteById(token);
            out.put("loggedOut", true);
        } else {
            out.put("loggedOut", false);
        }
        return out;
    }

    private static String logoutFeatureKey(String sessionHash) {
        return "logout:" + sessionHash.substring(0, 32);
    }

    @Transactional
    public void deleteAccountProtected(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        if (isProtectionLocked(prefs)) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Disable Uninstall Protection before deleting your account.");
        }
        deleteAccount(user);
    }

    @Transactional
    public void deleteAccount(AppUser user) {
        String uid = user.getId();
        String email = normalizeEmail(user.getEmail());
        sessionRepo.deleteByUserId(uid);
        otpRepo.deleteByEmailIgnoreCase(email);
        resetRepo.deleteByEmailIgnoreCase(email);
        focusRepo.deleteByUserId(uid);
        scheduleRepo.deleteByUserId(uid);
        ruleRepo.deleteByUserId(uid);
        protectedActionRepo.deleteByUserId(uid);
        friendRepo.deleteByInviterIdOrInviteeId(uid, uid);
        approvalRepo.deleteByRequesterIdOrApproverId(uid, uid);
        emailInviteRepo.deleteByInviterId(uid);
        for (EmailInvitation inv : emailInviteRepo.findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(email)) {
            if (EmailInvitation.isOpen(inv.getStatus())
                    || inv.getStatus() == EmailInvitation.Status.ACCEPTED) {
                inv.setStatus(EmailInvitation.Status.REVOKED);
                inv.setRespondedAt(Instant.now());
                emailInviteRepo.save(inv);
                clearPartnerConfiguration(inv.getInviter(), email);
            }
        }
        prefsRepo.findById(uid).ifPresent(prefsRepo::delete);
        sessionRepo.flush();
        userRepo.deleteById(uid);
    }

    // ---------- Unified User Data & Settings ----------

    @Transactional
    public Map<String, Object> getUserData(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        prefs = getOrCreatePrefs(user);
        return buildUserState(user, prefs);
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveUserData(AppUser user, Map<String, Object> body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        prefs = getOrCreatePrefs(user);

        if (body.get("toggles") instanceof Map<?, ?> rawToggles) {
            Map<String, Boolean> current = decodeBooleanMap(prefs.getTogglesJson());
            for (Map.Entry<?, ?> e : rawToggles.entrySet()) {
                String k = String.valueOf(e.getKey());
                if (VALID_TOGGLES.contains(k)) {
                    boolean next = Boolean.TRUE.equals(e.getValue());
                    if ("uninstall".equals(k) && next && !isProtectionLocked(prefs)) {
                        throw new ApiException(HttpStatus.BAD_REQUEST,
                                "Choose a protection duration to enable this setting.");
                    }
                    if (Boolean.TRUE.equals(current.get(k)) && !next) {
                        if ("uninstall".equals(k)) {
                            // Uninstall Protection is never turned off through the generic
                            // settings write: it has its own confirmation + waiting flow, so a
                            // refresh or a direct API call cannot skip the delay or the partner.
                            throw new ApiException(HttpStatus.FORBIDDEN,
                                    "Use the Uninstall Protection disable flow to turn this off. "
                                    + "It requires a confirmation and a waiting period.");
                        }
                        authorizeProtectedDisable(user, prefs, k);
                    }
                    current.put(k, next);
                }
            }
            prefs.setTogglesJson(encodeBooleanMap(current));
        }

        if (body.containsKey("partnerMode")) {
            String pm = body.get("partnerMode") == null ? "" : String.valueOf(body.get("partnerMode"));
            if (!VALID_PARTNER_MODES.contains(pm)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid accountability partner mode.");
            }
            String prevMode = prefs.getPartnerMode() == null ? "" : prefs.getPartnerMode();
            String prevEmail = normalizeEmail(prefs.getPartnerEmail());
            String nextEmail = "friend".equals(pm)
                    ? normalizeEmail(body.get("partnerEmail") == null ? "" : String.valueOf(body.get("partnerEmail")))
                    : "";
            boolean modeOrEmailChanged = !pm.equals(prevMode) || !nextEmail.equalsIgnoreCase(prevEmail);
            if (modeOrEmailChanged) {
                // Friend -> Myself is authorized by the exact server-issued confirmation
                // text alone. Partner approval is not a second gate for this transition,
                // including while Uninstall Protection is on. Other departures from Friend
                // mode still require partner approval.
                boolean switchingFriendToMyself = "friend".equals(prevMode) && "myself".equals(pm);
                if (switchingFriendToMyself
                        && !tryConsumeReadyMyselfAction(user, MODE_TO_MYSELF_KEY)
                        && !tryConsumeGrant(user, MODE_TO_MYSELF_KEY)) {
                    throw new ApiException(HttpStatus.FORBIDDEN,
                            "Switching to Myself mode requires the exact confirmation text. "
                                    + "Start the Myself confirmation for this mode change first.");
                }
                boolean hasAcceptedPartner = "friend".equals(prevMode) && hasAcceptedPartnership(user, prevEmail);
                boolean requiresPartnerApprovalForSwitch = !switchingFriendToMyself
                        && (isProtectionLocked(prefs) || hasAcceptedPartner);
                if ("friend".equals(prevMode) && requiresPartnerApprovalForSwitch) {
                    if (!"friend".equals(pm)) {
                        // Friend -> TimeDelay/none (not Myself) while protection is ON, or while an
                        // accepted partner is active, requires the partner's approval. The stored
                        // mode changes only when the partner approves.
                        // REQUIRES_NEW: the CONFLICT thrown below rolls back this
                        // settings write, but the approval request + emailed token
                        // must survive it.
                        Map<String, Object> approval = createApprovalInNewTx(user,
                                "Switch accountability mode from Friend to "
                                        + (pm.isEmpty() ? "no partner" : pm),
                                MODE_SWITCH_KEY, ApprovalRequest.Action.MODE_SWITCH,
                                pm, "partner_mode", null);
                        String detail = Boolean.TRUE.equals(approval.get("duplicate"))
                                ? "A mode-change approval request is already pending."
                                : "An approval request was emailed to your Accountability Partner.";
                        throw new ApiException(HttpStatus.CONFLICT,
                                "Your Accountability Partner must approve this mode change. " + detail
                                        + " The current mode stays active until they respond.");
                    }
                    if (!nextEmail.equalsIgnoreCase(prevEmail)) {
                        throw new ApiException(HttpStatus.FORBIDDEN,
                                "Changing the configured partner requires removing the current partner first.");
                    }
                }
                if ("friend".equals(pm)) {
                    validateEmail(nextEmail);
                    if (nextEmail.equalsIgnoreCase(user.getEmail())) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "Choose someone other than yourself.");
                    }
                    if (!hasAcceptedPartnership(user, nextEmail)) {
                        throw new ApiException(HttpStatus.CONFLICT,
                                "Your partner must accept a valid invitation before Friend mode can be activated.");
                    }
                }
                // Enforce mode-switch authorization even when Uninstall Protection is OFF:
                // Myself -> Friend requires the Myself confirmation, and leaving TimeDelay requires
                // completing its 24-hour waiting period. (When Uninstall Protection is ON, all
                // non-Friend mode changes require authorization.)
                if (!"friend".equals(prevMode) && !prevMode.isEmpty()
                        && (isProtectionLocked(prefs)
                            || ("myself".equals(prevMode) && "friend".equals(pm))
                            || ("timedelay".equals(prevMode) && !pm.equals(prevMode)))) {
                    authorizeProtectedDisable(user, prefs, "partner");
                }
                if ("friend".equals(pm)) {
                    if (!prevEmail.isEmpty() && !prevEmail.equalsIgnoreCase(nextEmail)) {
                        disconnectPartnerLink(user, prevEmail);
                    }
                    prefs.setPartnerEmail(nextEmail);
                } else {
                    if ("friend".equals(prevMode) && !prevEmail.isEmpty()) {
                        disconnectPartnerLink(user, prevEmail);
                    }
                    prefs.setPartnerEmail("");
                }
                prefs.setPartnerMode(pm);
                if (switchingFriendToMyself) {
                    // Same transaction as the mode change: protection comes off now, and
                    // any Friend approval still open for this switch or for turning
                    // protection off cannot keep the account in a half-switched state.
                    releaseUninstallProtection(prefs);
                    retireOpenApprovals(user, ApprovalRequest.Action.MODE_SWITCH);
                    retireOpenApprovals(user, ApprovalRequest.Action.UNINSTALL_DISABLE);
                }
            }
        }

        if (body.get("screen") instanceof Map<?, ?> scr) {
            applyScreenValidation(prefs, scr);
        }

        // Waiting periods are pre-commitments: they may only be lowered/edited while
        // protection is OFF, so they can never be shortened to bypass an active delay.
        if (body.containsKey("uninstallDisableWaitMinutes") && !isProtectionLocked(prefs)) {
            int minutes = parseWaitMinutes(body.get("uninstallDisableWaitMinutes"));
            prefs.setUninstallDisableWaitMinutes(minutes);
        }
        if (body.containsKey("friendApprovalWaitMinutes") && !isProtectionLocked(prefs)) {
            int minutes = parseWaitMinutes(body.get("friendApprovalWaitMinutes"));
            prefs.setFriendApprovalWaitMinutes(minutes);
        }

        // pending.delay is server-managed only. Client-supplied values are ignored so
        // an accountability delay cannot be forged through the generic settings write.

        if (body.get("lists") instanceof Map<?, ?> lists) {
            Map<String, BlockRule> previousRules = capturePreviousRules(user);
            if ((isProtectionLocked(prefs) || isAccountabilityEnabled(prefs)) && !previousRules.isEmpty()) {
                Set<String> submittedKeys = collectSubmittedRuleKeys(lists);
                for (String existingKey : previousRules.keySet()) {
                    if (!submittedKeys.contains(existingKey)) {
                        throw new ApiException(HttpStatus.FORBIDDEN,
                                "Existing blocklist entries cannot be deleted through bulk save while Accountability or Uninstall Protection is active.");
                    }
                }
            }
            prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
            prefsRepo.save(prefs);
            ruleRepo.deleteByUserId(user.getId());
            ruleRepo.flush();
            saveRulesForType(user, lists.get("block"), BlockRule.ListType.BLOCK, previousRules);
            saveRulesForType(user, lists.get("white"), BlockRule.ListType.WHITE, previousRules);
        } else {
            prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
            prefsRepo.save(prefs);
        }

        return buildUserState(user, prefs);
    }

    private static int parseWaitMinutes(Object raw) {
        int minutes;
        try {
            minutes = raw instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(raw).trim());
        } catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Waiting period must be a whole number of minutes.");
        }
        if (minutes < 0 || minutes > MAX_UNINSTALL_WAIT_MINUTES) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Waiting period must be between 0 and " + MAX_UNINSTALL_WAIT_MINUTES + " minutes.");
        }
        return minutes;
    }

    private Set<String> collectSubmittedRuleKeys(Map<?, ?> lists) {
        Set<String> keys = new HashSet<>();
        collectKeysForList(lists.get("block"), BlockRule.ListType.BLOCK, keys);
        collectKeysForList(lists.get("white"), BlockRule.ListType.WHITE, keys);
        return keys;
    }

    private void collectKeysForList(Object rawMap, BlockRule.ListType listType, Set<String> out) {
        if (!(rawMap instanceof Map<?, ?> m)) return;
        collectKeysForItems(m.get("apps"), listType, BlockRule.ItemType.APP, out);
        collectKeysForItems(m.get("sites"), listType, BlockRule.ItemType.SITE, out);
    }

    private void collectKeysForItems(Object rawList, BlockRule.ListType listType, BlockRule.ItemType itemType, Set<String> out) {
        if (!(rawList instanceof List<?> items)) return;
        for (Object item : items) {
            String n = normalizeListItem(itemType, item == null ? "" : String.valueOf(item));
            if (n != null) out.add(ruleKey(listType, itemType, n));
        }
    }

    @Transactional
    public Map<String, Object> getSettings(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        prefs = getOrCreatePrefs(user);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("toggles", decodeBooleanMap(prefs.getTogglesJson()));
        res.put("screen", buildScreenMap(prefs));
        res.put("partnerMode", prefs.getPartnerMode());
        res.put("partnerEmail", prefs.getPartnerEmail());
        res.put("uninstallDisableWaitMinutes", prefs.getUninstallDisableWaitMinutes());
        res.put("friendApprovalWaitMinutes", prefs.getFriendApprovalWaitMinutes());
        res.put("pending", buildPendingMap(prefs));
        res.put("uninstallProtection", buildProtectionMap(prefs));
        return res;
    }

    @Transactional
    public Map<String, Object> protectionStatus(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        return buildProtectionMap(prefs);
    }

    @Transactional
    public Map<String, Object> startUninstallProtection(AppUser user, int days) {
        if (days < 1 || days > 365) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Protection duration must be from 1 to 365 days.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        if (isProtectionLocked(prefs)) {
            throw new ApiException(HttpStatus.CONFLICT, "Uninstall protection is already locked.");
        }
        Instant now = Instant.now();
        Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
        toggles.put("uninstall", true);
        prefs.setTogglesJson(encodeBooleanMap(toggles));
        prefs.setUninstallProtectionStartedAt(now);
        prefs.setUninstallProtectionExpiresAt(now.plus(days, ChronoUnit.DAYS));
        prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
        prefsRepo.save(prefs);
        return buildProtectionMap(prefs);
    }

    private boolean isProtectionLocked(UserPreferences prefs) {
        return prefs.getUninstallProtectionExpiresAt() != null
                && prefs.getUninstallProtectionExpiresAt().isAfter(Instant.now());
    }

    private boolean isAccountabilityEnabled(UserPreferences prefs) {
        String mode = prefs.getPartnerMode();
        return mode != null && !mode.isBlank();
    }

    private void refreshExpiredProtection(UserPreferences prefs) {
        if (prefs.getUninstallProtectionExpiresAt() == null
                || prefs.getUninstallProtectionExpiresAt().isAfter(Instant.now())) return;
        Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
        if (Boolean.TRUE.equals(toggles.get("uninstall"))) {
            toggles.put("uninstall", false);
            prefs.setTogglesJson(encodeBooleanMap(toggles));
            prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
            prefsRepo.save(prefs);
        }
    }

    private Map<String, Object> buildProtectionMap(UserPreferences prefs) {
        Instant started = prefs.getUninstallProtectionStartedAt();
        Instant expires = prefs.getUninstallProtectionExpiresAt();
        boolean active = expires != null && expires.isAfter(Instant.now());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("active", active);
        result.put("startedAt", started == null ? null : started.toString());
        result.put("expiresAt", expires == null ? null : expires.toString());
        result.put("remainingMillis", active ? Math.max(0, expires.toEpochMilli() - System.currentTimeMillis()) : 0);
        result.put("backendSettingsLocked", active);
        result.put("extensionRemovalEnforced", false);
        result.put("managedPolicyRequired", true);
        return result;
    }

    // ---------- Uninstall Protection disable flow (mode-dependent) ----------

    /**
     * Effective disable mode for Uninstall Protection. "friend" when an Accountability
     * Partner is configured (their approval is required); otherwise the owner completes a
     * randomized confirmation plus a server-timed waiting period ("myself").
     */
    private String effectiveDisableMode(UserPreferences prefs) {
        String mode = prefs.getPartnerMode() == null ? "" : prefs.getPartnerMode();
        if ("friend".equals(mode) && !normalizeEmail(prefs.getPartnerEmail()).isBlank()) return "friend";
        return "myself";
    }

    private int effectiveUninstallWaitMinutes(UserPreferences prefs) {
        int minutes = prefs.getUninstallDisableWaitMinutes();
        if (minutes < 0) minutes = 0;
        return Math.min(minutes, MAX_UNINSTALL_WAIT_MINUTES);
    }

    private int effectiveFriendWaitMinutes(UserPreferences prefs) {
        int minutes = prefs.getFriendApprovalWaitMinutes();
        if (minutes < 0) minutes = 0;
        return Math.min(minutes, MAX_UNINSTALL_WAIT_MINUTES);
    }

    /** Overview of the disable process so the UI can show the mode, wait time and status. */
    @Transactional
    public Map<String, Object> uninstallDisableStatus(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        prefs = getOrCreatePrefs(user);
        boolean locked = isProtectionLocked(prefs);
        String mode = effectiveDisableMode(prefs);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("protectionActive", locked);
        res.put("mode", mode);
        // Myself mode has no applicable waiting period -> report 0 so the UI never
        // shows a stale friend/timedelay delay. TimeDelay keeps its configured wait.
        res.put("waitMinutes", "friend".equals(mode) ? effectiveFriendWaitMinutes(prefs)
                : ("timedelay".equals(prefs.getPartnerMode()) ? effectiveUninstallWaitMinutes(prefs) : 0));
        res.put("serverNowMillis", System.currentTimeMillis());
        if (!locked) {
            res.put("pending", false);
            res.put("status", "none");
            return res;
        }
        if ("friend".equals(mode)) {
            res.putAll(approvalStatus(user, UNINSTALL_KEY));
            res.put("pending", "pending".equals(res.get("status")));
        } else {
            Map<String, Object> pending = decodePendingSelfUninstall(prefs.getPendingSelfUninstallJson());
            Optional<ProtectedActionState> actionState =
                    protectedActionRepo.findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), UNINSTALL_KEY);
            long unlockAt = pending != null ? asLong(pending.get("unlockAt"))
                    : (actionState.map(s -> s.getUnlockAt().toEpochMilli()).orElse(0L));
            if (unlockAt > 0) {
                res.put("pending", true);
                res.put("status", "pending");
                res.put("unlockAt", unlockAt);
                res.put("confirmed", actionState.map(ProtectedActionState::isConfirmed).orElse(false));
                res.put("remainingMillis", Math.max(0, unlockAt - System.currentTimeMillis()));
            } else {
                res.put("pending", false);
                res.put("status", "none");
            }
        }
        return res;
    }

    /**
     * Begin disabling Uninstall Protection. In friend mode this emails the accepted
     * partner an approval request; in myself mode it issues a fresh randomized phrase and
     * a server-side unlock time. The protection stays on throughout.
     */
    @Transactional
    public Map<String, Object> startUninstallDisable(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        prefs = getOrCreatePrefs(user);
        if (!isProtectionLocked(prefs)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Uninstall Protection is not active.");
        }
        String mode = effectiveDisableMode(prefs);
        if ("friend".equals(mode)) {
            Map<String, Object> res = new LinkedHashMap<>(requestApproval(user,
                    "Turn off Uninstall Protection", UNINSTALL_KEY,
                    ApprovalRequest.Action.UNINSTALL_DISABLE, "uninstall", "feature", null));
            res.put("mode", "friend");
            return res;
        }
        // Myself mode: the exact confirmation text alone disables protection — no
        // post-confirmation waiting period and no second confirmation. TimeDelay
        // keeps its configured waiting period.
        long waitMinutes = "timedelay".equals(prefs.getPartnerMode())
                ? effectiveUninstallWaitMinutes(prefs) : 0L;
        Instant nowInstant = Instant.now();
        long now = nowInstant.toEpochMilli();
        Map<String, Object> existingJson = decodePendingSelfUninstall(prefs.getPendingSelfUninstallJson());
        ProtectedActionState state = protectedActionRepo
                .findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), UNINSTALL_KEY)
                .orElse(null);

        // Preserve an in-flight waiting period only when one actually applies
        // (TimeDelay). Myself mode has no wait, so any stale unlock left over from
        // a previous mode/config must not keep blocking the disable.
        long existingUnlock = waitMinutes > 0
                ? (existingJson != null && asLong(existingJson.get("unlockAt")) > 0
                    ? asLong(existingJson.get("unlockAt"))
                    : (state != null ? state.getUnlockAt().toEpochMilli() : 0L))
                : 0L;
        long unlockAt = waitMinutes <= 0 ? now : (existingUnlock > 0 ? existingUnlock : now + waitMinutes * 60_000L);

        PhraseResult phraseResult = generateVariedPhrase(state == null ? null : state.getLastTemplateIdx());
        String phraseHash = hashResetToken(phraseResult.phrase());

        if (state == null) {
            state = new ProtectedActionState();
            state.setUserId(user.getId());
            state.setActionKey(UNINSTALL_KEY);
            state.setIssuedAt(nowInstant);
            state.setUnlockAt(Instant.ofEpochMilli(unlockAt));
        }
        state.setChallengeHash(phraseHash);
        state.setLastTemplateIdx(phraseResult.templateIdx());
        state.setExpiresAt(nowInstant.plusMillis(SELF_CHALLENGE_TTL_MS));
        protectedActionRepo.save(state);

        prefs.setPendingSelfUninstallJson(encodePendingSelfUninstall(phraseHash, now, unlockAt));
        prefsRepo.save(prefs);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("mode", "myself");
        res.put("phrase", phraseResult.phrase());
        res.put("waitMinutes", waitMinutes);
        res.put("unlockAt", unlockAt);
        res.put("serverNowMillis", now);
        res.put("remainingMillis", Math.max(0, unlockAt - now));
        return res;
    }

    /**
     * Verify the randomized phrase for myself mode. Exact character-for-character matching
     * is enforced on the backend. A correct phrase before the waiting period has elapsed
     * keeps the protection on and reports the remaining time; only once the server-side
     * unlock time has passed is the protection actually turned off.
     */
    @Transactional
    public Map<String, Object> confirmUninstallDisable(AppUser user, String phrase) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        if (!isProtectionLocked(prefs)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Uninstall Protection is not active.");
        }
        if (!"myself".equals(effectiveDisableMode(prefs))) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Your Accountability Partner must approve this change.");
        }
        Map<String, Object> pending = decodePendingSelfUninstall(prefs.getPendingSelfUninstallJson());
        ProtectedActionState state = protectedActionRepo
                .findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), UNINSTALL_KEY)
                .orElse(null);
        if (pending == null && state == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Start the confirmation step first.");
        }
        String submitted = normalizeConfirmationText(phrase);
        String stored = pending != null ? String.valueOf(pending.get("hash")) : state.getChallengeHash();
        if (submitted.isEmpty() || stored == null || !MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8),
                hashResetToken(submitted).getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The exact confirmation text did not match. Nothing was changed.");
        }
        if (state != null && state.getExpiresAt() != null && state.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Confirmation phrase expired. Request a new phrase and try again.");
        }
        long unlockAt = pending != null ? asLong(pending.get("unlockAt")) : state.getUnlockAt().toEpochMilli();
        long now = System.currentTimeMillis();
        if (now < unlockAt) {
            if (state != null && !state.isConfirmed()) {
                state.setConfirmed(true);
                state.setConfirmedAt(Instant.now());
                protectedActionRepo.save(state);
            }
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("confirmed", true);
            res.put("disabled", false);
            res.put("unlockAt", unlockAt);
            res.put("serverNowMillis", now);
            res.put("remainingMillis", unlockAt - now);
            res.put("message", "Confirmation accepted. Uninstall Protection stays on until the "
                    + "waiting period ends.");
            return res;
        }
        if (state != null) {
            state.setConfirmed(true);
            state.setConfirmedAt(Instant.now());
            state.setUsed(true);
            protectedActionRepo.save(state);
        }
        Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
        toggles.put("uninstall", false);
        prefs.setTogglesJson(encodeBooleanMap(toggles));
        prefs.setUninstallProtectionExpiresAt(Instant.now());
        prefs.setPendingSelfUninstallJson(null);
        prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
        prefsRepo.save(prefs);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("confirmed", true);
        res.put("disabled", true);
        res.put("protection", buildProtectionMap(prefs));
        return res;
    }

    private record PhraseResult(String phrase, int templateIdx) {}

    /**
     * Four-line confirmation text. Each line is readable, the whole phrase is long
     * enough that it has to be typed deliberately, and the words and codes change
     * every time. The same template is not used twice in a row.
     */
    private PhraseResult generateVariedPhrase(Integer lastTemplateIdx) {
        int templateCount = 4;
        int idx = random.nextInt(templateCount);
        if (lastTemplateIdx != null && idx == lastTemplateIdx) {
            idx = (idx + 1 + random.nextInt(templateCount - 1)) % templateCount;
        }
        String w1 = pickWord(CONFIRM_WORDS);
        String w2 = pickDistinctWord(CONFIRM_WORDS, w1);
        String w3 = pickDistinctWord(CONFIRM_WORDS, w1, w2);
        String w4 = pickDistinctWord(CONFIRM_WORDS, w1, w2, w3);
        String adj = pickWord(CONFIRM_ADJECTIVES);
        String adj2 = pickDistinctWord(CONFIRM_ADJECTIVES, adj);
        String verb = pickWord(CONFIRM_VERBS);
        String verb2 = pickDistinctWord(CONFIRM_VERBS, verb);
        String code4 = randomAlphaNum(4);
        String code5 = randomAlphaNum(5);
        String num3 = String.format("%03d", 100 + random.nextInt(900));
        String num4 = String.format("%04d", random.nextInt(10000));

        String phrase = switch (idx) {
            case 0 -> String.join("\n",
                    "I " + verb + " this change with a " + adj + " mind.",
                    "First code: " + capitalize(w1) + "-" + num4 + "-" + code4 + ".",
                    "Second code: " + capitalize(w2) + " / " + capitalize(w3) + " / " + num3 + ".",
                    "Final check: " + verb2 + " " + adj2 + " " + capitalize(w4) + ".");
            case 1 -> String.join("\n",
                    "Read every line, then type this confirmation in full.",
                    "Line one: " + verb + " the " + adj + " " + w1 + ".",
                    "Line two: " + code5 + "-" + num4 + "-" + w2 + ".",
                    "Line three: " + capitalize(w3) + " and " + w4 + " (" + num3 + ").");
            case 2 -> String.join("\n",
                    "This confirmation counts only when every line matches.",
                    "Action word: " + verb + ".",
                    "Marker: " + adj + "-" + w1 + "-" + code4 + ".",
                    "Closing pair: " + capitalize(w2) + " " + num4 + " / " + capitalize(w3) + " " + num3 + ".");
            default -> String.join("\n",
                    "Type all four lines with the same spelling and spaces.",
                    capitalize(verb) + " " + adj + " " + w1 + ".",
                    "Reference " + code4 + " " + num4 + " " + w2 + ".",
                    "Check " + w3 + ", then " + w4 + ", then " + num3 + ".");
        };
        return new PhraseResult(phrase, idx);
    }

    /** Exact-match confirmation text, with line endings normalized so a typed phrase still matches. */
    private static String normalizeConfirmationText(String phrase) {
        if (phrase == null) return "";
        return phrase.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    /**
     * Turns Uninstall Protection off inside the current transaction.
     * Used when Friend mode has just been left for Myself, so a later
     * Friend approval is not required to finish the change.
     */
    private void releaseUninstallProtection(UserPreferences prefs) {
        Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
        if (!isProtectionLocked(prefs) && !Boolean.TRUE.equals(toggles.get("uninstall"))) {
            return;
        }
        toggles.put("uninstall", false);
        prefs.setTogglesJson(encodeBooleanMap(toggles));
        prefs.setUninstallProtectionExpiresAt(Instant.now());
        prefs.setPendingSelfUninstallJson(null);
    }

    /** Drops open Friend approvals for one action so they cannot apply after the mode has changed. */
    private void retireOpenApprovals(AppUser user, ApprovalRequest.Action action) {
        for (ApprovalRequest.Status status : List.of(
                ApprovalRequest.Status.PENDING, ApprovalRequest.Status.APPROVED)) {
            for (ApprovalRequest req : approvalRepo.findByRequesterIdAndStatusOrderByCreatedAtDesc(
                    user.getId(), status)) {
                if (req.getActionType() != action) continue;
                req.setStatus(ApprovalRequest.Status.EXPIRED);
                req.setFailureReason("superseded-by-myself-switch");
                approvalRepo.save(req);
            }
        }
    }

    private String pickWord(String[] pool) {
        return pool[random.nextInt(pool.length)];
    }

    private String pickDistinctWord(String[] pool, String... exclude) {
        Set<String> ex = Set.of(exclude);
        for (int i = 0; i < 12; i++) {
            String candidate = pool[random.nextInt(pool.length)];
            if (!ex.contains(candidate)) return candidate;
        }
        return pool[random.nextInt(pool.length)];
    }

    private String randomAlphaNum(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private String encodePendingSelfUninstall(String phraseHash, long issuedAt, long unlockAt) {
        return "v1|" + phraseHash + "|" + issuedAt + "|" + unlockAt;
    }

    private Map<String, Object> decodePendingSelfUninstall(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] parts = raw.split("\\|", 4);
        if (parts.length < 4 || !"v1".equals(parts[0])) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hash", parts[1]);
        m.put("issuedAt", parseLongSafe(parts[2]));
        m.put("unlockAt", parseLongSafe(parts[3]));
        return m;
    }

    private static long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : parseLongSafe(String.valueOf(value));
    }

    /**
     * Additive, versioned rule snapshot for native device clients. It is a contract
     * for enforcement, not enforcement itself: the client must apply these rules.
     */
    public Map<String, Object> getDeviceRules(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
        List<BlockingSchedule> userSchedules = scheduleRepo.findByUserIdOrderByCreatedAtAsc(user.getId());
        Set<String> scheduledCategories = new HashSet<>();
        boolean anyScheduleUsesAdult = false;
        for (BlockingSchedule schedule : userSchedules) {
            if (schedule.isEnabled() && schedule.getCategories() != null) {
                List<String> cats = Arrays.stream(schedule.getCategories().split(","))
                        .map(String::trim).filter(s -> !s.isEmpty()).toList();
                if (cats.contains("adult")) anyScheduleUsesAdult = true;
                if (isScheduleActiveNow(schedule)) {
                    scheduledCategories.addAll(cats);
                }
            }
        }
        Map<String, List<String>> adultFeedRules = externalListService != null
                && (Boolean.TRUE.equals(toggles.get("adult")) || scheduledCategories.contains("adult") || anyScheduleUsesAdult)
                ? externalListService.domainsForCategory("external_adult") : Map.of();
        int adultFeedDomainCount = adultFeedRules.values().stream().mapToInt(List::size).sum();
        Map<String, Long> userCategoryCounts = new HashMap<>();
        for (BlockRule rule : ruleRepo.findByUserIdOrderByCreatedAtDesc(user.getId())) {
            if (rule.getListType() == BlockRule.ListType.BLOCK
                    && rule.getItemType() == BlockRule.ItemType.SITE
                    && rule.getCategory() != null && !rule.getCategory().isBlank()) {
                userCategoryCounts.merge(rule.getCategory(), 1L, Long::sum);
            }
        }

        Map<String, Object> categories = new LinkedHashMap<>();
        for (String key : CATEGORY_ORDER) {
            List<String> builtIn = CATEGORY_DOMAINS.getOrDefault(key, List.of());
            Map<String, Object> category = new LinkedHashMap<>();
            category.put("enabled", Boolean.TRUE.equals(toggles.get(key)));
            category.put("userRuleCount", userCategoryCounts.getOrDefault(key, 0L));
            category.put("builtInRuleCount", builtIn.size());
            category.put("builtInDomains", builtIn);
            category.put("builtInComplete", false);
            category.put("source", builtIn.isEmpty() ? "device-required" : "built-in best-effort");
            if ("adult".equals(key)) category.put("feedDomainCount", adultFeedDomainCount);
            categories.put(key, category);
        }

        List<Map<String, Object>> externalSources = new ArrayList<>();
        if (externalListService != null) {
            for (ExternalListService.SourceStatus status : externalListService.status()) {
                Map<String, Object> source = new LinkedHashMap<>();
                source.put("id", status.id());
                source.put("label", status.label());
                source.put("category", status.category());
                source.put("enabled", status.enabled());
                source.put("loaded", status.loaded());
                source.put("domainCount", status.domainCount());
                source.put("fetchedAt", status.fetchedAt() == null ? null : status.fetchedAt().toString());
                source.put("attribution", status.attribution());
                externalSources.add(source);
            }
        }
        Map<String, Object> externalLists = new LinkedHashMap<>();
        externalLists.put("enforceThreat", externalListService != null && externalListService.enforceThreat());
        externalLists.put("enforceAdTracker", externalListService != null && externalListService.enforceAdTracker());
        externalLists.put("sources", externalSources);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("contractVersion", 1);
        res.put("version", Math.max(1L, prefs.getRuleVersion()));
        res.put("generatedAt", Instant.now().toString());
        res.put("serverTimeMillis", System.currentTimeMillis());
        res.put("serverTimeZone", ZoneId.systemDefault().getId());
        res.put("toggles", toggles);
        res.put("lists", getLists(user));
        res.put("ruleDetails", ruleDetails(user));
        res.put("categoryDomains", CATEGORY_DOMAINS);
        res.put("feedRules", adultFeedRules.isEmpty() ? Map.of() : Map.of("adult", adultFeedRules));
        res.put("categories", categories);
        res.put("schedules", getSchedules(user));
        res.put("focus", getActiveFocus(user));
        res.put("pending", buildPendingMap(prefs));
        res.put("screen", buildScreenMap(prefs));
        res.put("externalLists", externalLists);
        res.put("enforcement", Map.of(
                "backendVerdictOnly", true,
                "deviceEnforcementRequired", true,
                "note", "Backend evaluates rules but cannot block traffic; a device client must enforce them."
        ));
        return res;
    }

    @Transactional
    public Map<String, Object> updateSettings(AppUser user, Map<String, Object> body) {
        saveUserData(user, body);
        return getSettings(user);
    }

    // ---------- Blocklist & Whitelist & Rule Evaluation ----------

    public Map<String, Object> getLists(AppUser user) {
        List<BlockRule> all = ruleRepo.findByUserIdOrderByCreatedAtDesc(user.getId());
        List<String> blockApps = new ArrayList<>();
        List<String> blockSites = new ArrayList<>();
        List<String> whiteApps = new ArrayList<>();
        List<String> whiteSites = new ArrayList<>();
        for (BlockRule r : all) {
            if (r.getListType() == BlockRule.ListType.BLOCK) {
                if (r.getItemType() == BlockRule.ItemType.APP) blockApps.add(r.getRuleValue());
                else blockSites.add(r.getRuleValue());
            } else {
                if (r.getItemType() == BlockRule.ItemType.APP) whiteApps.add(r.getRuleValue());
                else whiteSites.add(r.getRuleValue());
            }
        }
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("apps", blockApps);
        block.put("sites", blockSites);
        Map<String, Object> white = new LinkedHashMap<>();
        white.put("apps", whiteApps);
        white.put("sites", whiteSites);
        Map<String, Object> lists = new LinkedHashMap<>();
        lists.put("block", block);
        lists.put("white", white);
        return lists;
    }

    @Transactional
    public Map<String, Object> addBlockRule(AppUser user, String rawListType, String rawItemType,
                                            String rawValue, String category) {
        return addBlockRule(user, rawListType, rawItemType, rawValue, category, null);
    }

    @Transactional
    public Map<String, Object> addBlockRule(AppUser user, String rawListType, String rawItemType,
                                            String rawValue, String category, Map<String, ?> options) {
        BlockRule.ListType listType = parseListType(rawListType);
        BlockRule.ItemType itemType = parseItemType(rawItemType);
        String normalized = normalizeListItem(itemType, rawValue);
        if (normalized == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Enter a valid " + (itemType == BlockRule.ItemType.APP ? "app name" : "keyword or website") + ".");
        }
        if (ruleRepo.existsByUserIdAndListTypeAndItemTypeAndRuleValueIgnoreCase(user.getId(), listType, itemType, normalized)) {
            throw new ApiException(HttpStatus.CONFLICT, "Already in the list.");
        }
        BlockRule rule = new BlockRule();
        rule.setUser(userRepo.getReferenceById(user.getId()));
        rule.setListType(listType);
        rule.setItemType(itemType);
        rule.setRuleValue(normalized);
        rule.setCategory(normalizeCategory(category));
        rule.setSource("USER");
        applyRuleOptions(rule, options);
        ruleRepo.save(rule);
        bumpRuleVersion(user);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("item", normalized);
        res.put("lists", getLists(user));
        return res;
    }

    @Transactional
    public Map<String, Object> updateBlockRule(
            AppUser user, String rawListType, String rawItemType, String rawOldValue, String rawNewValue) {
        return updateBlockRule(user, rawListType, rawItemType, rawOldValue, rawNewValue, null);
    }

    @Transactional
    public Map<String, Object> updateBlockRule(
            AppUser user, String rawListType, String rawItemType, String rawOldValue,
            String rawNewValue, Map<String, ?> options) {
        BlockRule.ListType listType = parseListType(rawListType);
        BlockRule.ItemType itemType = parseItemType(rawItemType);
        if (rawOldValue == null || rawOldValue.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "oldValue is required.");
        }
        String normalized = normalizeListItem(itemType, rawNewValue);
        if (normalized == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Enter a valid " + (itemType == BlockRule.ItemType.APP ? "app name" : "keyword or website") + ".");
        }
        List<BlockRule> existing = ruleRepo.findByUserIdAndListTypeAndItemTypeOrderByCreatedAtDesc(user.getId(), listType, itemType);
        BlockRule target = existing.stream()
                .filter(r -> r.getRuleValue().equalsIgnoreCase(rawOldValue.trim()))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Item not found in list."));
        boolean duplicate = existing.stream()
                .anyMatch(r -> !r.getId().equals(target.getId()) && r.getRuleValue().equalsIgnoreCase(normalized));
        if (duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "Already in the list.");
        }
        target.setRuleValue(normalized);
        applyRuleOptions(target, options);
        ruleRepo.save(target);
        bumpRuleVersion(user);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("item", normalized);
        res.put("lists", getLists(user));
        return res;
    }

    @Transactional
    public Map<String, Object> removeBlockRule(AppUser user, String rawListType, String rawItemType, String value) {
        BlockRule.ListType listType = parseListType(rawListType);
        BlockRule.ItemType itemType = parseItemType(rawItemType);
        if (value == null || value.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "value is required.");
        }
        List<BlockRule> existing = ruleRepo.findByUserIdAndListTypeAndItemTypeOrderByCreatedAtDesc(user.getId(), listType, itemType);
        BlockRule target = existing.stream()
                .filter(r -> r.getRuleValue().equalsIgnoreCase(value.trim()))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Item not found in list."));

        // Accountability Protection must be enforced at the rule level, not only in the
        // UI: while Uninstall Protection OR Accountability is enabled, removing an existing
        // keyword/rule requires the active Accountability authorization mechanism for THAT
        // SPECIFIC rule. The key is derived from the rule, so an authorization for one entry
        // can never authorize removing a different one.
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        completeReadyApprovedActions(user);
        boolean protectionOn = isProtectionLocked(prefs);
        boolean accountabilityOn = isAccountabilityEnabled(prefs);
        if (protectionOn || accountabilityOn) {
            String featureKey = blocklistFeatureKey(listType, itemType, target.getRuleValue());
            String rawMode = prefs.getPartnerMode() == null ? "" : prefs.getPartnerMode();
            String mode = protectionOn ? effectiveDisableMode(prefs) : rawMode;
            if ("friend".equals(mode)) {
                if (!tryConsumeGrant(user, featureKey)) {
                    // Create + email a partner approval request for this specific rule only.
                    // The approval stores the rule's id, so approving it deletes exactly this
                    // rule and can never authorize removing a different blocklist entry.
                    Map<String, Object> req = createApprovalInNewTx(user,
                            "Remove \"" + target.getRuleValue() + "\" from the MindFort Blocklist",
                            featureKey, ApprovalRequest.Action.BLOCKLIST_DELETE, target.getId(), "block_rule", null);
                    boolean duplicate = Boolean.TRUE.equals(req.get("duplicate"));
                    String msg = duplicate
                            ? "Your Accountability Partner must approve this deletion. An approval request is already pending."
                            : "Your Accountability Partner must approve this deletion.";
                    throw new ApiException(HttpStatus.FORBIDDEN, msg);
                }
            } else if ("timedelay".equals(mode)) {
                if (!tryConsumeGrant(user, featureKey)) {
                    throw new ApiException(HttpStatus.FORBIDDEN,
                            "Accountability is enabled. Complete the 24-hour waiting period before deleting \""
                                    + target.getRuleValue() + "\".");
                }
            } else {
                if (!tryConsumeReadyMyselfAction(user, featureKey) && !tryConsumeGrant(user, featureKey)) {
                    throw new ApiException(HttpStatus.FORBIDDEN,
                            protectionOn
                                    ? "Myself confirmation and waiting period required before deleting \""
                                            + target.getRuleValue() + "\"."
                                    : "Accountability is enabled. Complete the Myself confirmation before deleting \""
                                            + target.getRuleValue() + "\".");
                }
            }
        }

        ruleRepo.delete(target);
        bumpRuleVersion(user);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("removed", value.trim());
        res.put("lists", getLists(user));
        return res;
    }

    /** A stable, bounded per-rule key so approvals never leak across different rules. */
    static String blocklistFeatureKey(BlockRule.ListType listType, BlockRule.ItemType itemType, String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        String digest = sha256Hex("blocklist:" + listType.name() + ":" + itemType.name() + ":" + normalized);
        return "blocklist:" + listType.name() + ":" + itemType.name() + ":" + digest.substring(0, 32);
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private Map<String, Object> createApprovalInNewTx(AppUser user, String label, String featureKey,
                                                      ApprovalRequest.Action action, String resourceId,
                                                      String resourceType, String baseUrlOverride) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> requestApproval(user, label, featureKey,
                action, resourceId, resourceType, baseUrlOverride));
    }

    /** Status of a pending/approved partner request for one specific blocklist rule. */
    @Transactional
    public Map<String, Object> blocklistApprovalStatus(AppUser user, String rawListType, String rawItemType, String value) {
        BlockRule.ListType listType = parseListType(rawListType);
        BlockRule.ItemType itemType = parseItemType(rawItemType);
        String key = blocklistFeatureKey(listType, itemType, value);
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        boolean protectionOn = isProtectionLocked(prefs);
        String rawMode = prefs.getPartnerMode() == null ? "" : prefs.getPartnerMode();
        String mode = protectionOn ? effectiveDisableMode(prefs) : rawMode;
        Map<String, Object> res = new LinkedHashMap<>();
        if ("timedelay".equals(mode)) {
            Map<String, Long> delays = decodeLongMap(prefs.getPendingDelayJson());
            Long unlockAt = delays.get(key);
            long now = System.currentTimeMillis();
            res.put("mode", "timedelay");
            res.put("status", unlockAt == null ? "none" : (now >= unlockAt ? "ready" : "pending"));
            if (unlockAt != null) {
                res.put("unlockAt", unlockAt);
                res.put("remainingMillis", Math.max(0L, unlockAt - now));
            }
        } else if ("myself".equals(mode)) {
            res.putAll(myselfActionStatus(user, prefs, key));
            res.put("mode", "myself");
        } else {
            res.putAll(approvalStatus(user, key));
            res.put("mode", "friend");
        }
        res.put("featureKey", key);
        return res;
    }

    public Map<String, Object> evaluateTarget(AppUser user, String rawTarget, String rawType) {
        if (rawTarget == null || rawTarget.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Target app or website/URL is required.");
        }
        if (rawTarget.length() > MAX_TARGET_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Target is too long.");
        }
        String target = rawTarget.trim().toLowerCase();
        String type = rawType == null ? "site" : rawType.trim().toLowerCase();
        UserPreferences prefs = getOrCreatePrefs(user);
        Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
        List<BlockRule> rules = ruleRepo.findByUserIdOrderByCreatedAtDesc(user.getId());
        Map<String, Object> screen = buildScreenMap(prefs);

        if ("app".equals(type)) {
            boolean whitelisted = rules.stream().filter(BlockRule::isEnabled)
                    .anyMatch(r -> r.getListType() == BlockRule.ListType.WHITE
                            && r.getItemType() == BlockRule.ItemType.APP && r.getRuleValue().equalsIgnoreCase(target));
            if (whitelisted) return Map.of("blocked", false, "reason", "whitelisted_app");

            boolean blocked = rules.stream().filter(BlockRule::isEnabled)
                    .anyMatch(r -> r.getListType() == BlockRule.ListType.BLOCK
                            && r.getItemType() == BlockRule.ItemType.APP && r.getRuleValue().equalsIgnoreCase(target));
            if (blocked) return Map.of("blocked", true, "reason", "blocklist_app", "screen", screen);

            return Map.of("blocked", false, "reason", "allowed");
        }

        String cleanUrl = target.replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
        String domain = cleanUrl.split("[/?#]")[0];

        boolean whiteSite = rules.stream()
                .filter(r -> r.getListType() == BlockRule.ListType.WHITE && r.getItemType() == BlockRule.ItemType.SITE)
                .filter(BlockRule::isEnabled)
                .anyMatch(r -> matchesRule(r, cleanUrl, domain));
        if (whiteSite) return Map.of("blocked", false, "reason", "whitelisted_site");

        Optional<BlockRule> matchedBlock = rules.stream()
                .filter(r -> r.getListType() == BlockRule.ListType.BLOCK && r.getItemType() == BlockRule.ItemType.SITE)
                .filter(BlockRule::isEnabled)
                .filter(r -> matchesRule(r, cleanUrl, domain))
                .min(Comparator.comparingInt(BlockRule::getPriority)
                        .thenComparing(Comparator.comparing(BlockRule::getCreatedAt).reversed()));
        if (matchedBlock.isPresent()) {
            String val = matchedBlock.get().getRuleValue();
            String kind = val.contains(".") ? "blocklist_domain" : "blocklist_keyword";
            return Map.of("blocked", true, "reason", kind, "matchedRule", val, "screen", screen);
        }

        for (Map.Entry<String, List<String>> entry : CATEGORY_DOMAINS.entrySet()) {
            if (Boolean.TRUE.equals(toggles.get(entry.getKey()))
                    && entry.getValue().stream().anyMatch(cleanUrl::contains)) {
                return Map.of("blocked", true, "reason", "category_" + entry.getKey(), "screen", screen);
            }
        }

        // Feed-backed category protections. These act like category rules: they only
        // apply while the matching user toggle is on, and they sit above schedules
        // and global external threat/ad-tracker enforcement in precedence.
        if (externalListService != null) {
            if (Boolean.TRUE.equals(toggles.get("adult"))) {
                Optional<String> adultSource = externalListService.matchingAdultSource(domain);
                if (adultSource.isPresent()) {
                    return Map.of("blocked", true, "reason", "external_adult",
                            "matchedRule", adultSource.get() + ":" + domain, "screen", screen);
                }
            }
            if (Boolean.TRUE.equals(toggles.get("gambling"))) {
                Optional<String> gamblingSource = externalListService.matchingGamblingSource(domain);
                if (gamblingSource.isPresent()) {
                    return Map.of("blocked", true, "reason", "external_gambling",
                            "matchedRule", gamblingSource.get() + ":" + domain, "screen", screen);
                }
            }
        }

        List<BlockingSchedule> schedules = scheduleRepo.findByUserIdOrderByCreatedAtAsc(user.getId());
        for (BlockingSchedule sched : schedules) {
            if (!isScheduleActiveNow(sched)) continue;
            if (sched.getSites() != null && !sched.getSites().isBlank()) {
                for (String site : sched.getSites().split(",")) {
                    String s = site.trim().toLowerCase();
                    if (!s.isEmpty() && matchesSiteOrKeyword(s, cleanUrl, domain, false)) {
                        return Map.of("blocked", true, "reason", "schedule_" + sched.getName(),
                                "matchedRule", s, "screen", screen);
                    }
                }
            }
            if (sched.getCategories() != null && !sched.getCategories().isBlank()) {
                for (String cat : sched.getCategories().split(",")) {
                    List<String> patterns = CATEGORY_DOMAINS.getOrDefault(cat.trim(), List.of());
                    if (patterns.stream().anyMatch(cleanUrl::contains)) {
                        return Map.of("blocked", true, "reason", "schedule_" + sched.getName(), "screen", screen);
                    }
                }
            }
        }

        if (externalListService != null && externalListService.enforceThreat()) {
            Optional<String> threatSource = externalListService.matchingThreatSource(domain);
            if (threatSource.isPresent()) {
                return Map.of(
                        "blocked", true,
                        "reason", "external_threat",
                        "matchedRule", threatSource.get() + ":" + domain,
                        "screen", screen
                );
            }
        }

        if (externalListService != null && externalListService.enforceAdTracker()) {
            Optional<String> trackerSource = externalListService.matchingAdTrackerSource(domain);
            if (trackerSource.isPresent()) {
                return Map.of(
                        "blocked", true,
                        "reason", "external_ad_tracker",
                        "matchedRule", trackerSource.get() + ":" + domain,
                        "screen", screen
                );
            }
        }

        return Map.of("blocked", false, "reason", "allowed");
    }

    // ---------- Schedules & Focus Mode ----------

    public List<Map<String, Object>> getSchedules(AppUser user) {
        return scheduleRepo.findByUserIdOrderByCreatedAtAsc(user.getId()).stream()
                .map(this::toScheduleMap)
                .toList();
    }

    @Transactional
    public Map<String, Object> createSchedule(AppUser user, Map<String, Object> body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required.");
        }
        String name = String.valueOf(body.getOrDefault("name", "")).trim();
        String startTime = String.valueOf(body.getOrDefault("startTime", "09:00")).trim();
        String endTime = String.valueOf(body.getOrDefault("endTime", "17:00")).trim();
        if (name.isEmpty() || name.length() > 60) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Schedule name must be 1–60 characters.");
        }
        if (!TIME_RE.matcher(startTime).matches() || !TIME_RE.matcher(endTime).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Start and end times must use HH:MM format.");
        }

        BlockingSchedule sched = new BlockingSchedule();
        sched.setUser(userRepo.getReferenceById(user.getId()));
        sched.setName(name);
        sched.setStartTime(startTime);
        sched.setEndTime(endTime);
        sched.setDaysOfWeek(joinDays(body.get("daysOfWeek")));
        sched.setCategories(joinCategories(body.get("categories")));
        sched.setSites(joinScheduleSites(body.get("sites")));
        sched.setTimeZone(normalizeTimeZone(body.get("timeZone")));
        sched.setEnabled(!Boolean.FALSE.equals(body.get("enabled")));
        BlockingSchedule saved = scheduleRepo.save(sched);
        bumpRuleVersion(user);
        return toScheduleMap(saved);
    }

    @Transactional
    public Map<String, Object> updateSchedule(AppUser user, String id, Map<String, Object> body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Request body is required.");
        }
        BlockingSchedule sched = scheduleRepo.findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Schedule not found."));

        UserPreferences protectionPrefs = getOrCreatePrefs(user);
        refreshExpiredProtection(protectionPrefs);
        if (isProtectionLocked(protectionPrefs) && sched.isEnabled()
                && (body.containsKey("enabled") || body.containsKey("categories")
                    || body.containsKey("sites") || body.containsKey("timeZone")
                    || body.containsKey("startTime") || body.containsKey("endTime") || body.containsKey("daysOfWeek"))) {
            authorizeProtectedDisable(user, protectionPrefs, "sched_" + id);
        }

        if (body.containsKey("name")) {
            String name = String.valueOf(body.get("name")).trim();
            if (name.isEmpty() || name.length() > 60) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Schedule name must be 1–60 characters.");
            }
            sched.setName(name);
        }
        if (body.containsKey("startTime")) {
            String st = String.valueOf(body.get("startTime")).trim();
            if (!TIME_RE.matcher(st).matches()) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid startTime.");
            sched.setStartTime(st);
        }
        if (body.containsKey("endTime")) {
            String et = String.valueOf(body.get("endTime")).trim();
            if (!TIME_RE.matcher(et).matches()) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid endTime.");
            sched.setEndTime(et);
        }
        if (body.containsKey("daysOfWeek")) {
            sched.setDaysOfWeek(joinDays(body.get("daysOfWeek")));
        }
        if (body.containsKey("categories")) {
            sched.setCategories(joinCategories(body.get("categories")));
        }
        if (body.containsKey("sites")) {
            sched.setSites(joinScheduleSites(body.get("sites")));
        }
        if (body.containsKey("timeZone")) {
            sched.setTimeZone(normalizeTimeZone(body.get("timeZone")));
        }
        if (body.containsKey("enabled")) {
            sched.setEnabled(Boolean.TRUE.equals(body.get("enabled")));
        }
        BlockingSchedule saved = scheduleRepo.save(sched);
        bumpRuleVersion(user);
        return toScheduleMap(saved);
    }

    @Transactional
    public void deleteSchedule(AppUser user, String id) {
        BlockingSchedule sched = scheduleRepo.findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Schedule not found."));
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        if (isProtectionLocked(prefs) && sched.isEnabled()) {
            authorizeProtectedDisable(user, prefs, "sched_" + id);
        }
        scheduleRepo.delete(sched);
        bumpRuleVersion(user);
    }

    public Map<String, Object> getActiveFocus(AppUser user) {
        long now = System.currentTimeMillis();
        return focusRepo.findFirstByUserIdAndActiveTrueAndEndTimeGreaterThan(user.getId(), now)
                .map(this::toFocusMap)
                .orElse(null);
    }

    @Transactional
    public Map<String, Object> startFocus(AppUser user, int minutes) {
        if (minutes < 1 || minutes > 240) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Duration must be between 1 and 240 minutes.");
        }
        List<FocusSession> prev = focusRepo.findByUserIdAndActiveTrue(user.getId());
        for (FocusSession f : prev) {
            f.setActive(false);
        }
        focusRepo.saveAll(prev);

        long now = System.currentTimeMillis();
        FocusSession session = new FocusSession();
        session.setUser(userRepo.getReferenceById(user.getId()));
        session.setDurationMinutes(minutes);
        session.setStartTime(now);
        session.setEndTime(now + minutes * 60_000L);
        session.setActive(true);
        FocusSession saved = focusRepo.save(session);
        bumpRuleVersion(user);
        return toFocusMap(saved);
    }

    @Transactional
    public void stopFocus(AppUser user) {
        List<FocusSession> prev = focusRepo.findByUserIdAndActiveTrue(user.getId());
        for (FocusSession f : prev) {
            f.setActive(false);
        }
        focusRepo.saveAll(prev);
        bumpRuleVersion(user);
    }

    // ---------- Accountability Partner ----------

    @Transactional
    public Map<String, Object> requestFriendApproval(AppUser user, String featureLabel) {
        if (featureLabel == null || featureLabel.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "featureLabel is required.");
        }
        if (featureLabel.trim().length() > MAX_LABEL_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "featureLabel must be at most 80 characters.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        if (!"friend".equals(prefs.getPartnerMode()) || prefs.getPartnerEmail().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Friend accountability partner is not configured.");
        }
        String code = generateSixDigitCode();
        long at = System.currentTimeMillis();
        prefs.setPendingFriendJson(encodeFriendPending(passwordEncoder.encode(code), featureLabel.trim(), at));
        prefsRepo.save(prefs);
        bumpRuleVersion(user);

        boolean mailed = emailService.sendFriendApprovalEmail(
                prefs.getPartnerEmail(), user.getEmail(), featureLabel.trim(), code);
        if (!mailed) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Approval email could not be sent. Check your email settings and try again.");
        }
        return Map.of(
                "partnerEmail", prefs.getPartnerEmail(),
                "label", featureLabel.trim(),
                "at", at
        );
    }

    public Map<String, Object> verifyFriendApproval(AppUser user, String code) {
        return verifyFriendApproval(user, code, null);
    }

    // Deliberately not transactional: failed attempts must persist even though an
    // ApiException is thrown. Each repository save is atomic on its own.
    public Map<String, Object> verifyFriendApproval(AppUser user, String code, String featureLabel) {
        UserPreferences prefs = getOrCreatePrefs(user);
        String submitted = code == null ? "" : code.trim();
        if (!submitted.matches("^\\d{6}$")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter the 6-digit approval code.");
        }
        Map<String, Object> pending = decodeFriendPending(prefs.getPendingFriendJson());
        if (pending == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No active approval request found.");
        }
        long now = System.currentTimeMillis();
        long at = ((Number) pending.get("at")).longValue();
        long lockedUntil = pending.get("lockedUntil") instanceof Number n ? n.longValue() : 0L;
        if (lockedUntil > now) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many incorrect approval codes. Try again later.");
        }
        if (now - at > DELAY_MS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Approval request has expired.");
        }
        String pendingLabel = String.valueOf(pending.get("label"));
        if (featureLabel != null && !featureLabel.isBlank() && !featureLabel.trim().equals(pendingLabel)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Approval code is for a different request.");
        }

        boolean matches;
        if (pending.get("codeHash") instanceof String hash && !hash.isBlank()) {
            matches = passwordEncoder.matches(submitted, hash);
        } else {
            // Legacy plaintext pending rows remain valid until used, then are cleared.
            matches = submitted.equals(pending.get("code"));
        }
        if (!matches) {
            int attempts = pending.get("attempts") instanceof Number n ? n.intValue() : 0;
            attempts++;
            long newLock = attempts >= MAX_FRIEND_ATTEMPTS
                    ? now + FRIEND_LOCK_MINUTES * 60_000L : 0L;
            if (pending.get("codeHash") == null && pending.get("code") instanceof String legacyCode) {
                pending.put("codeHash", passwordEncoder.encode(legacyCode));
                pending.remove("code");
                pending.put("legacy", false);
            }
            pending.put("attempts", attempts);
            pending.put("lockedUntil", newLock);
            prefs.setPendingFriendJson(encodeFriendPending(pending));
            prefsRepo.save(prefs);
            if (newLock > 0) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many incorrect approval codes. Try again later.");
            }
            throw new ApiException(HttpStatus.BAD_REQUEST, "Incorrect approval code.");
        }

        prefs.setPendingFriendJson(null);
        prefsRepo.save(prefs);
        bumpRuleVersion(user);
        return Map.of("approved", true);
    }

    @Transactional
    public Map<String, Object> startDelay(AppUser user, String featureKey) {
        String key = (featureKey == null || featureKey.isBlank()) ? "partner" : featureKey.trim();
        if (key.length() > MAX_FEATURE_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "featureKey must be at most 80 characters.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        Map<String, Long> delays = decodeLongMap(prefs.getPendingDelayJson());
        long now = System.currentTimeMillis();
        Long existingUnlock = delays.get(key);
        // Never restart or shorten an in-flight waiting period on repeated requests.
        long unlockAt = (existingUnlock != null && existingUnlock > 0) ? existingUnlock : (now + DELAY_MS);
        delays.put(key, unlockAt);
        prefs.setPendingDelayJson(encodeLongMap(delays));
        prefsRepo.save(prefs);
        bumpRuleVersion(user);
        return Map.of("featureKey", key, "unlockAt", unlockAt,
                "serverNowMillis", now, "remainingMillis", Math.max(0, unlockAt - now));
    }

    private boolean tryConsumeGrant(AppUser user, String featureKey) {
        String key = user.getId() + ":" + featureKey;
        Long grant = myselfGrants.remove(key);
        return grant != null && grant >= System.currentTimeMillis();
    }

    private boolean tryConsumeReadyMyselfAction(AppUser user, String actionKey) {
        Optional<ProtectedActionState> opt =
                protectedActionRepo.findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), actionKey);
        if (opt.isEmpty()) return false;
        ProtectedActionState s = opt.get();
        Instant now = Instant.now();
        if (!s.isConfirmed() || now.isBefore(s.getUnlockAt())) {
            return false;
        }
        s.setUsed(true);
        protectedActionRepo.save(s);
        return true;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> myselfActionStatus(AppUser user, String actionKey) {
        // Read-only: never create prefs here. A missing row means defaults apply.
        UserPreferences prefs = prefsRepo.findById(user.getId()).orElseGet(UserPreferences::new);
        return myselfActionStatus(user, prefs, actionKey);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> myselfActionStatus(AppUser user, UserPreferences prefs, String actionKey) {
        String key = requireFeatureKey(actionKey);
        Optional<ProtectedActionState> opt =
                protectedActionRepo.findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), key);
        int waitMinutes = effectiveUninstallWaitMinutes(prefs);
        long now = System.currentTimeMillis();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("actionKey", key);
        res.put("waitMinutes", waitMinutes);
        res.put("serverNowMillis", now);
        if (opt.isEmpty()) {
            res.put("status", "none");
            res.put("pending", false);
            res.put("confirmed", false);
            res.put("ready", false);
            res.put("remainingMillis", 0L);
            return res;
        }
        ProtectedActionState s = opt.get();
        long unlockAt = s.getUnlockAt().toEpochMilli();
        long rem = Math.max(0L, unlockAt - now);
        boolean ready = s.isConfirmed() && rem == 0L;
        res.put("status", ready ? "ready" : "pending");
        res.put("pending", true);
        res.put("confirmed", s.isConfirmed());
        res.put("ready", ready);
        res.put("unlockAt", unlockAt);
        res.put("remainingMillis", rem);
        return res;
    }

    @Transactional
    public Map<String, Object> startMyselfAction(AppUser user, String actionKey) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        return startMyselfAction(user, prefs, actionKey);
    }

    @Transactional
    public Map<String, Object> startMyselfAction(AppUser user, UserPreferences prefs, String actionKey) {
        String key = requireFeatureKey(actionKey);
        // Friend -> Myself is confirmed by the text alone. The uninstall waiting period
        // must not turn that confirmation into a second step.
        boolean immediate = MODE_TO_MYSELF_KEY.equals(key);
        long waitMinutes = immediate ? 0L
                : (isProtectionLocked(prefs) ? effectiveUninstallWaitMinutes(prefs) : 0L);
        Instant now = Instant.now();
        ProtectedActionState state = protectedActionRepo
                .findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), key)
                .orElse(null);

        if (immediate && state != null && state.isConfirmed()) {
            state.setUnlockAt(now);
            protectedActionRepo.save(state);
            long nowMs = now.toEpochMilli();
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("actionKey", key);
            res.put("phrase", "");
            res.put("ready", true);
            res.put("waitMinutes", 0L);
            res.put("unlockAt", nowMs);
            res.put("serverNowMillis", nowMs);
            res.put("remainingMillis", 0L);
            res.put("expiresAt", state.getExpiresAt() == null ? nowMs : state.getExpiresAt().toEpochMilli());
            return res;
        }

        // Preserve any existing waiting period so refreshes/tabs/restarts never reset it.
        // The Friend -> Myself phrase is the exception: it is ready as soon as it matches.
        Instant unlockAt = immediate ? now
                : (state != null && state.getUnlockAt() != null)
                ? state.getUnlockAt()
                : now.plus(waitMinutes, ChronoUnit.MINUTES);
        if (state != null && immediate) {
            state.setUnlockAt(now);
        }

        PhraseResult phraseResult = generateVariedPhrase(state == null ? null : state.getLastTemplateIdx());
        String phraseHash = hashResetToken(phraseResult.phrase());

        if (state == null) {
            state = new ProtectedActionState();
            state.setUserId(user.getId());
            state.setActionKey(key);
            state.setIssuedAt(now);
            state.setUnlockAt(unlockAt);
        }
        state.setChallengeHash(phraseHash);
        state.setLastTemplateIdx(phraseResult.templateIdx());
        state.setExpiresAt(now.plusMillis(SELF_CHALLENGE_TTL_MS));
        protectedActionRepo.save(state);

        long nowMs = now.toEpochMilli();
        long unlockMs = unlockAt.toEpochMilli();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("actionKey", key);
        res.put("phrase", phraseResult.phrase());
        res.put("waitMinutes", waitMinutes);
        res.put("unlockAt", unlockMs);
        res.put("serverNowMillis", nowMs);
        res.put("remainingMillis", Math.max(0L, unlockMs - nowMs));
        res.put("expiresAt", state.getExpiresAt().toEpochMilli());
        res.put("ready", false);
        return res;
    }

    @Transactional
    public Map<String, Object> confirmMyselfAction(AppUser user, String actionKey, String phrase) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        return confirmMyselfAction(user, prefs, actionKey, phrase, false);
    }

    @Transactional
    public Map<String, Object> confirmMyselfAction(AppUser user, UserPreferences prefs,
                                                   String actionKey, String phrase, boolean consumeIfReady) {
        String key = requireFeatureKey(actionKey);
        ProtectedActionState state = protectedActionRepo
                .findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), key)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Start the confirmation step first."));
        Instant now = Instant.now();
        if (state.getExpiresAt() == null || state.getExpiresAt().isBefore(now)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Confirmation phrase expired. Request a new phrase.");
        }
        String submitted = normalizeConfirmationText(phrase);
        if (submitted.isEmpty() || state.getChallengeHash() == null || !MessageDigest.isEqual(
                state.getChallengeHash().getBytes(StandardCharsets.UTF_8),
                hashResetToken(submitted).getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The exact confirmation text did not match. Nothing was changed.");
        }
        state.setConfirmed(true);
        state.setConfirmedAt(now);

        long unlockMs = state.getUnlockAt().toEpochMilli();
        long nowMs = now.toEpochMilli();
        boolean ready = !now.isBefore(state.getUnlockAt());
        if (ready && consumeIfReady) {
            state.setUsed(true);
        }
        protectedActionRepo.save(state);
        if (ready && !consumeIfReady) {
            myselfGrants.put(user.getId() + ":" + key, nowMs + 60_000L);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("confirmed", true);
        res.put("ready", ready);
        res.put("unlockAt", unlockMs);
        res.put("serverNowMillis", nowMs);
        res.put("remainingMillis", Math.max(0L, unlockMs - nowMs));
        if (!ready) {
            res.put("message", "Confirmation accepted. The action stays locked until the waiting period ends.");
        }
        return res;
    }

    private void authorizeProtectedDisable(AppUser user, UserPreferences prefs, String featureKey) {
        if (isProtectionLocked(prefs)) {
            if (tryConsumeReadyMyselfAction(user, featureKey) || tryConsumeGrant(user, featureKey)) return;
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Uninstall protection is locked. Complete the required authorization for this change.");
        }
        if ("uninstall".equals(featureKey)) return;
        String mode = prefs.getPartnerMode();
        if (mode == null || mode.isBlank()) return;
        if ("myself".equals(mode)) {
            if (tryConsumeReadyMyselfAction(user, featureKey) || tryConsumeGrant(user, featureKey)) return;
            throw new ApiException(HttpStatus.FORBIDDEN, "Complete the Myself challenge before disabling this feature.");
        }
        if ("timedelay".equals(mode)) {
            if (tryConsumeGrant(user, featureKey)) return;
            throw new ApiException(HttpStatus.FORBIDDEN, "The 24-hour waiting period is still active.");
        }
        if ("friend".equals(mode)) {
            if (tryConsumeGrant(user, featureKey)) return;
            throw new ApiException(HttpStatus.FORBIDDEN, "Friend approval is required before disabling this feature.");
        }
    }

    @Transactional
    public Map<String, Object> startMyselfChallenge(AppUser user, String featureKey) {
        String key = requireFeatureKey(featureKey);
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        // When Uninstall Protection is active, issue a persistent challenge tied to the waiting period.
        if (isProtectionLocked(prefs)) {
            Map<String, Object> action = startMyselfAction(user, prefs, key);
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("challenge", action.get("phrase"));
            res.put("expiresAt", action.get("expiresAt"));
            res.put("unlockAt", action.get("unlockAt"));
            res.put("remainingMillis", action.get("remainingMillis"));
            res.put("serverNowMillis", action.get("serverNowMillis"));
            return res;
        }
        PhraseResult phraseResult = generateVariedPhrase(null);
        long expiresAt = System.currentTimeMillis() + 120_000L;
        myselfChallenges.put(user.getId() + ":" + key, new Object[]{phraseResult.phrase(), expiresAt});
        return Map.of("challenge", phraseResult.phrase(), "expiresAt", expiresAt,
                "serverNowMillis", System.currentTimeMillis());
    }

    @Transactional
    public Map<String, Object> verifyMyselfChallenge(AppUser user, String featureKey, String response) {
        String key = requireFeatureKey(featureKey);
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        if (isProtectionLocked(prefs)) {
            Map<String, Object> out = confirmMyselfAction(user, prefs, key, response, false);
            Map<String, Object> res = new LinkedHashMap<>(out);
            res.put("verified", Boolean.TRUE.equals(out.get("ready")));
            return res;
        }
        String mapKey = user.getId() + ":" + key;
        Object[] challenge = myselfChallenges.remove(mapKey);
        if (challenge == null || ((Number) challenge[1]).longValue() < System.currentTimeMillis()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Challenge expired. Generate a new challenge.");
        }
        String expected = challenge[0] instanceof String s ? normalizeConfirmationText(s) : "";
        String submitted = normalizeConfirmationText(response);
        if (expected.isEmpty() || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                submitted.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The text did not match. Nothing was changed.");
        }
        myselfGrants.put(mapKey, System.currentTimeMillis() + 60_000L);
        return Map.of("verified", true);
    }

    private String requireFeatureKey(String featureKey) {
        String key = featureKey == null ? "" : featureKey.trim();
        if (key.isEmpty() || key.length() > MAX_FEATURE_KEY_LENGTH) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid feature key.");
        return key;
    }

    @Transactional
    public Map<String, Object> cancelDelay(AppUser user, String featureKey) {
        String key = (featureKey == null || featureKey.isBlank()) ? "partner" : featureKey.trim();
        if (key.length() > MAX_FEATURE_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "featureKey must be at most 60 characters.");
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        Map<String, Long> delays = decodeLongMap(prefs.getPendingDelayJson());
        Long unlockAt = delays.get(key);
        if (unlockAt == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "No active delay found for this feature.");
        }
        if (unlockAt > System.currentTimeMillis()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The delay is still active.");
        }
        delays.remove(key);
        prefs.setPendingDelayJson(encodeLongMap(delays));
        myselfGrants.put(user.getId() + ":" + key, System.currentTimeMillis() + 60_000L);
        prefsRepo.save(prefs);
        bumpRuleVersion(user);
        return Map.of("cancelled", true, "featureKey", key);
    }

    // ---------- Internal Helpers ----------

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    private void validateEmail(String email) {
        if (email.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter your email address.");
        }
        if (email.length() > MAX_EMAIL_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Email address is too long.");
        }
        if (!EMAIL_RE.matcher(email).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
        }
    }

    private String generateSixDigitCode() {
        return String.valueOf(100000 + random.nextInt(900000));
    }

    private Optional<AppUser> findUserByEmail(String email) {
        return userRepo.findByEmail(email).or(() -> userRepo.findByEmailIgnoreCase(email));
    }

    private Optional<EmailOtp> findOtpByEmail(String email) {
        return otpRepo.findByEmail(email).or(() -> otpRepo.findByEmailIgnoreCase(email));
    }

    private void clearOtpCooldown(String email, Instant previousLastSentAt) {
        findOtpByEmail(email).ifPresent(rec -> {
            rec.setLastSentAt(previousLastSentAt);
            otpRepo.save(rec);
        });
    }

    private String issueOtp(String rawEmail, boolean enforceLimits) {
        String email = normalizeEmail(rawEmail);
        Instant now = Instant.now();
        EmailOtp rec = findOtpByEmail(email).orElseGet(EmailOtp::new);
        boolean existing = rec.getEmail() != null;

        if (enforceLimits && existing) {
            enforceOtpRequestLimits(rec, now);
        }

        String otp = generateSixDigitCode();
        rec.setEmail(email);
        rec.setCodeHash(passwordEncoder.encode(otp));
        rec.setExpiresAt(now.plus(Math.max(1, otpExpiryMinutes), ChronoUnit.MINUTES));
        rec.setLastSentAt(now);
        rec.setAttemptCount(0);
        rec.setLockedUntil(null);

        if (!existing || !enforceLimits) {
            rec.setWindowStartedAt(now);
            rec.setRequestCount(1);
        } else {
            if (rec.getWindowStartedAt() == null) {
                rec.setWindowStartedAt(now);
            }
            rec.setRequestCount((rec.getRequestCount() == null ? 0 : rec.getRequestCount()) + 1);
        }

        otpRepo.save(rec);
        return otp;
    }

    private void enforceOtpRequestLimits(EmailOtp rec, Instant now) {
        if (rec.getLockedUntil() != null && rec.getLockedUntil().isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many incorrect attempts. Verification is temporarily locked.");
        }
        if (rec.getLastSentAt() != null
                && rec.getLastSentAt().plus(Math.max(0, otpResendCooldownSeconds), ChronoUnit.SECONDS).isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Please wait before requesting another verification code.");
        }

        long count = rec.getRequestCount() == null ? 0L : rec.getRequestCount();
        Instant windowStart = rec.getWindowStartedAt();
        long windowMinutes = Math.max(1, otpRequestWindowMinutes);
        if (windowStart == null || !windowStart.plus(windowMinutes, ChronoUnit.MINUTES).isAfter(now)) {
            rec.setWindowStartedAt(now);
            rec.setRequestCount(0);
            count = 0L;
        }
        if (count >= Math.max(1, otpMaxRequestsPerWindow)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many verification code requests. Please try again later.");
        }
    }

    private long otpCooldownUntil(Instant from) {
        return from.plus(Math.max(0, otpResendCooldownSeconds), ChronoUnit.SECONDS).toEpochMilli();
    }

    private void enforceResetRequestLimits(PasswordResetToken rec, Instant now) {
        if (rec.getLockedUntil() != null && rec.getLockedUntil().isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many incorrect reset attempts. Password reset is temporarily locked.");
        }
        if (rec.getLastSentAt() != null
                && rec.getLastSentAt().plus(Math.max(0, resetResendCooldownSeconds), ChronoUnit.SECONDS).isAfter(now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Please wait before requesting another password reset email.");
        }

        long count = rec.getRequestCount() == null ? 0L : rec.getRequestCount();
        Instant windowStart = rec.getWindowStartedAt();
        long windowMinutes = Math.max(1, resetRequestWindowMinutes);
        if (windowStart == null || !windowStart.plus(windowMinutes, ChronoUnit.MINUTES).isAfter(now)) {
            rec.setWindowStartedAt(now);
            rec.setRequestCount(0);
            count = 0L;
        }
        if (count >= Math.max(1, resetMaxRequestsPerWindow)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many password reset requests. Please try again later.");
        }
    }

    private String generateResetToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hashResetToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private void validateNewPassword(String password, String confirmPassword) {
        if (password == null || password.length() < 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Password must be at least 8 characters.");
        }
        if (password.length() > MAX_PASSWORD_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Password must be at most 128 characters.");
        }
        if (!password.equals(confirmPassword)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Passwords do not match.");
        }
    }

    private String createSession(AppUser user) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        UserSession session = new UserSession();
        session.setToken(token);
        session.setUser(user);
        session.setExpiresAt(Instant.now().plus(30, ChronoUnit.DAYS));
        sessionRepo.save(session);
        return token;
    }

    private UserPreferences getOrCreatePrefs(AppUser user) {
        return prefsRepo.findById(user.getId()).orElseGet(() -> {
            UserPreferences p = new UserPreferences();
            p.setUser(userRepo.getReferenceById(user.getId()));
            return prefsRepo.save(p);
        });
    }

    private long bumpRuleVersion(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        long next = Math.max(1L, prefs.getRuleVersion()) + 1L;
        prefs.setRuleVersion(next);
        prefsRepo.save(prefs);
        return next;
    }

    private void applyScreenValidation(UserPreferences prefs, Map<?, ?> scr) {
        if (scr.containsKey("msg")) {
            String msg = scr.get("msg") == null ? "" : String.valueOf(scr.get("msg")).trim();
            if (msg.isEmpty() || msg.length() > 80) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Blocked screen message must be 1–80 characters.");
            }
            prefs.setScreenMsg(msg);
        }
        if (scr.containsKey("count")) {
            Object rawCount = scr.get("count");
            int c;
            if (rawCount instanceof Number num) {
                c = num.intValue();
            } else {
                try { c = Integer.parseInt(String.valueOf(rawCount)); }
                catch (NumberFormatException ex) { c = -1; }
            }
            if (c < 1 || c > 60) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Countdown must be a whole number from 1 to 60.");
            }
            prefs.setScreenCount(c);
        }
        if (scr.containsKey("redirect")) {
            String redir = scr.get("redirect") == null ? "" : String.valueOf(scr.get("redirect")).trim();
            if (!redir.isEmpty()) {
                try {
                    URI uri = URI.create(redir);
                    String scheme = uri.getScheme();
                    if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                        throw new IllegalArgumentException();
                    }
                } catch (Exception ex) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Redirect must be a valid http(s) URL.");
                }
            }
            prefs.setScreenRedirect(redir);
        }
    }

    private Map<String, BlockRule> capturePreviousRules(AppUser user) {
        Map<String, BlockRule> rules = new HashMap<>();
        for (BlockRule rule : ruleRepo.findByUserIdOrderByCreatedAtDesc(user.getId())) {
            if (rule.getRuleValue() != null) {
                rules.putIfAbsent(ruleKey(rule.getListType(), rule.getItemType(), rule.getRuleValue()), rule);
            }
        }
        return rules;
    }

    private String ruleKey(BlockRule.ListType listType, BlockRule.ItemType itemType, String value) {
        return listType.name() + ":" + itemType.name() + ":" + value.toLowerCase();
    }

    private void saveRulesForType(AppUser user, Object rawMap, BlockRule.ListType listType,
                                  Map<String, BlockRule> previousRules) {
        if (!(rawMap instanceof Map<?, ?> m)) return;
        saveRuleItems(user, m.get("apps"), listType, BlockRule.ItemType.APP, previousRules);
        saveRuleItems(user, m.get("sites"), listType, BlockRule.ItemType.SITE, previousRules);
    }

    private void saveRuleItems(AppUser user, Object rawList, BlockRule.ListType listType,
                               BlockRule.ItemType itemType, Map<String, BlockRule> previousRules) {
        if (!(rawList instanceof List<?> items)) return;
        if (items.size() > MAX_LIST_ITEMS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Too many list items. Maximum is 200.");
        }
        Set<String> seen = new HashSet<>();
        Instant base = Instant.now();
        int idx = 0;
        for (Object item : items) {
            String n = normalizeListItem(itemType, item == null ? "" : String.valueOf(item));
            if (n != null && seen.add(n.toLowerCase())) {
                BlockRule rule = new BlockRule();
                rule.setUser(userRepo.getReferenceById(user.getId()));
                rule.setListType(listType);
                rule.setItemType(itemType);
                rule.setRuleValue(n);
                BlockRule previous = previousRules.get(ruleKey(listType, itemType, n));
                if (previous != null) {
                    rule.setCategory(previous.getCategory());
                    rule.setEnabled(previous.isEnabled());
                    rule.setPriority(previous.getPriority());
                    rule.setSource(previous.getSource());
                    rule.setMatchWholeWord(previous.isMatchWholeWord());
                    rule.setDeviceScope(previous.getDeviceScope());
                    if (previous.getCreatedAt() != null) {
                        rule.setCreatedAt(previous.getCreatedAt());
                    }
                }
                if (rule.getCreatedAt() == null) {
                    rule.setCreatedAt(base.minusMillis(idx++));
                }
                ruleRepo.save(rule);
            }
        }
    }

    private BlockRule.ListType parseListType(String raw) {
        if ("block".equalsIgnoreCase(raw)) return BlockRule.ListType.BLOCK;
        if ("white".equalsIgnoreCase(raw)) return BlockRule.ListType.WHITE;
        throw new ApiException(HttpStatus.BAD_REQUEST, "listType must be block or white.");
    }

    private BlockRule.ItemType parseItemType(String raw) {
        if ("app".equalsIgnoreCase(raw) || "apps".equalsIgnoreCase(raw)) return BlockRule.ItemType.APP;
        if ("site".equalsIgnoreCase(raw) || "sites".equalsIgnoreCase(raw)) return BlockRule.ItemType.SITE;
        throw new ApiException(HttpStatus.BAD_REQUEST, "itemType must be apps or sites.");
    }

    private String normalizeListItem(BlockRule.ItemType itemType, String raw) {
        String v = raw == null ? "" : raw.trim();
        if (v.isEmpty() || v.length() > 120) return null;
        if (itemType == BlockRule.ItemType.APP) return v;
        String d = v.toLowerCase().replaceFirst("^https?://", "").replaceFirst("^www\\.", "").split("[/?#]")[0];
        if (d.matches("^[a-z0-9-]+(\\.[a-z0-9-]+)+$")) return d;
        return v.matches("^\\S+$") ? v.toLowerCase() : null;
    }

    private boolean matchesRule(BlockRule rule, String cleanUrl, String domain) {
        return matchesSiteOrKeyword(rule.getRuleValue(), cleanUrl, domain, rule.isMatchWholeWord());
    }

    private boolean matchesSiteOrKeyword(String entry, String cleanUrl, String domain) {
        return matchesSiteOrKeyword(entry, cleanUrl, domain, false);
    }

    private boolean matchesSiteOrKeyword(String entry, String cleanUrl, String domain, boolean wholeWord) {
        String e = entry.toLowerCase();
        if (e.contains(".")) {
            return domain.equals(e) || domain.endsWith("." + e);
        }
        if (!wholeWord) {
            return cleanUrl.contains(e);
        }
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(e) + "(?![a-z0-9])")
                .matcher(cleanUrl.toLowerCase()).find();
    }

    private boolean isScheduleActiveNow(BlockingSchedule sched) {
        if (!sched.isEnabled()) return false;
        ZoneId zone;
        try {
            zone = (sched.getTimeZone() == null || sched.getTimeZone().isBlank())
                    ? ZoneId.systemDefault() : ZoneId.of(sched.getTimeZone());
        } catch (RuntimeException ex) {
            zone = ZoneId.systemDefault();
        }
        ZonedDateTime zonedNow = ZonedDateTime.now(zone);
        LocalDateTime now = zonedNow.toLocalDateTime();
        String today = now.getDayOfWeek().name().substring(0, 3);
        if (sched.getDaysOfWeek() != null && !sched.getDaysOfWeek().isBlank()) {
            List<String> days = Arrays.stream(sched.getDaysOfWeek().split(","))
                    .map(String::trim).map(String::toUpperCase).toList();
            if (!days.isEmpty() && !days.contains(today)) return false;
        }
        LocalTime cur = now.toLocalTime();
        LocalTime start;
        LocalTime end;
        try {
            start = LocalTime.parse(sched.getStartTime());
            end = LocalTime.parse(sched.getEndTime());
        } catch (RuntimeException ex) {
            return false;
        }
        if (!start.isAfter(end)) {
            return !cur.isBefore(start) && !cur.isAfter(end);
        }
        return !cur.isBefore(start) || !cur.isAfter(end);
    }

    private Map<String, Object> buildUserState(AppUser user, UserPreferences prefs) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ruleVersion", Math.max(1L, prefs.getRuleVersion()));
        res.put("toggles", decodeBooleanMap(prefs.getTogglesJson()));
        res.put("lists", getLists(user));
        res.put("ruleDetails", ruleDetails(user));
        res.put("categoryDomains", CATEGORY_DOMAINS);
        res.put("partnerMode", prefs.getPartnerMode());
        res.put("partnerEmail", prefs.getPartnerEmail());
        res.put("pending", buildPendingMap(prefs));
        res.put("screen", buildScreenMap(prefs));
        res.put("uninstallProtection", buildProtectionMap(prefs));
        res.put("modeSwitch", approvalStatus(user, MODE_SWITCH_KEY));
        res.put("schedules", getSchedules(user));
        res.put("focus", getActiveFocus(user));
        return res;
    }

    private Map<String, Object> buildScreenMap(UserPreferences prefs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("msg", prefs.getScreenMsg());
        m.put("count", prefs.getScreenCount());
        m.put("redirect", prefs.getScreenRedirect());
        return m;
    }

    private Map<String, Object> buildPendingMap(UserPreferences prefs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("friend", sanitizeFriendPending(prefs.getPendingFriendJson()));
        m.put("delay", decodeLongMap(prefs.getPendingDelayJson()));
        return m;
    }

    private Map<String, Object> toScheduleMap(BlockingSchedule s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("name", s.getName());
        m.put("startTime", s.getStartTime());
        m.put("endTime", s.getEndTime());
        m.put("daysOfWeek", s.getDaysOfWeek().isBlank() ? List.of() : Arrays.asList(s.getDaysOfWeek().split(",")));
        m.put("categories", s.getCategories().isBlank() ? List.of() : Arrays.asList(s.getCategories().split(",")));
        m.put("sites", s.getSites().isBlank() ? List.of() : Arrays.asList(s.getSites().split(",")));
        m.put("timeZone", s.getTimeZone());
        m.put("enabled", s.isEnabled());
        m.put("createdAt", s.getCreatedAt().toString());
        return m;
    }

    private Map<String, Object> toFocusMap(FocusSession f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.getId());
        m.put("durationMinutes", f.getDurationMinutes());
        m.put("startTime", f.getStartTime());
        m.put("endTime", f.getEndTime());
        return m;
    }

    private void applyRuleOptions(BlockRule rule, Map<String, ?> options) {
        if (options == null) {
            return;
        }
        Object enabled = options.get("enabled");
        if (enabled != null) {
            rule.setEnabled(Boolean.parseBoolean(String.valueOf(enabled)));
        }
        Object wholeWord = options.get("matchWholeWord");
        if (wholeWord != null) {
            rule.setMatchWholeWord(Boolean.parseBoolean(String.valueOf(wholeWord)));
        }
        Object priority = options.get("priority");
        if (priority != null) {
            try {
                int p = Integer.parseInt(String.valueOf(priority).trim());
                if (p < 0 || p > 10000) {
                    throw new NumberFormatException();
                }
                rule.setPriority(p);
            } catch (NumberFormatException ex) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "priority must be a whole number from 0 to 10000.");
            }
        }
        Object scope = options.get("deviceScope");
        if (scope != null) {
            String s = String.valueOf(scope).trim().toLowerCase();
            if (!VALID_DEVICE_SCOPES.contains(s)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "deviceScope must be one of: all, android, windows, browser.");
            }
            rule.setDeviceScope(s);
        }
    }

    private List<Map<String, Object>> ruleDetails(AppUser user) {
        return ruleRepo.findByUserIdOrderByCreatedAtDesc(user.getId()).stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("listType", r.getListType().name().toLowerCase());
            m.put("itemType", r.getItemType().name().toLowerCase());
            m.put("value", r.getRuleValue());
            m.put("category", r.getCategory());
            m.put("enabled", r.isEnabled());
            m.put("priority", r.getPriority());
            m.put("source", r.getSource());
            m.put("matchWholeWord", r.isMatchWholeWord());
            m.put("deviceScope", r.getDeviceScope());
            m.put("createdAt", r.getCreatedAt() == null ? null : r.getCreatedAt().toString());
            m.put("updatedAt", r.getUpdatedAt() == null ? null : r.getUpdatedAt().toString());
            return m;
        }).toList();
    }

    private String normalizeCategory(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        if (value.length() > MAX_LABEL_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "category must be at most 80 characters.");
        }
        return value;
    }

    private String joinDays(Object raw) {
        if (raw instanceof List<?> list && !list.isEmpty()) {
            if (list.size() > VALID_DAYS.size()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Too many days of the week.");
            }
            String joined = String.join(",", list.stream()
                    .map(x -> String.valueOf(x).trim().toUpperCase())
                    .filter(VALID_DAYS::contains)
                    .distinct()
                    .toList());
            if (!joined.isEmpty()) return joined;
        }
        return "MON,TUE,WED,THU,FRI";
    }

    private String joinCategories(Object raw) {
        if (raw instanceof List<?> list && !list.isEmpty()) {
            if (list.size() > VALID_TOGGLES.size()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Too many categories.");
            }
            return String.join(",", list.stream().map(String::valueOf).filter(VALID_TOGGLES::contains).toList());
        }
        return "";
    }

    /**
     * Normalizes schedule-scoped sites/keywords into the stored comma-separated form.
     * Accepts a JSON list or a comma-separated string; entries are trimmed, lowercased
     * and deduplicated, and the result is bounded to the column size.
     */
    private String joinScheduleSites(Object raw) {
        List<String> items = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) items.add(String.valueOf(o));
        } else if (raw != null) {
            items.addAll(Arrays.asList(String.valueOf(raw).split(",")));
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String item : items) {
            String s = item.trim().toLowerCase(Locale.ROOT);
            if (s.isEmpty()) continue;
            if (s.length() > 200) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Each schedule site/keyword must be at most 200 characters.");
            }
            seen.add(s);
            if (seen.size() > 50) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "A schedule can hold at most 50 sites/keywords.");
            }
        }
        String joined = String.join(",", seen);
        if (joined.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Schedule sites/keywords are too long.");
        }
        return joined;
    }

    /** Validates an IANA time-zone id; blank input clears the override (server default). */
    private String normalizeTimeZone(Object raw) {
        if (raw == null) return null;
        String tz = String.valueOf(raw).trim();
        if (tz.isEmpty()) return null;
        if (tz.length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Time zone must be at most 64 characters.");
        }
        try {
            return ZoneId.of(tz).getId();
        } catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown time zone. Use an IANA id like Asia/Kolkata.");
        }
    }

    private Map<String, Boolean> decodeBooleanMap(String raw) {
        Map<String, Boolean> map = new LinkedHashMap<>();
        for (String k : VALID_TOGGLES) map.put(k, false);
        if (raw == null || raw.isBlank()) return map;
        String trimmed = raw.trim();
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
            for (String part : trimmed.split(",")) {
                String[] kv = part.split(":", 2);
                if (kv.length == 2) {
                    String k = kv[0].trim().replaceAll("^\"|\"$", "");
                    if (VALID_TOGGLES.contains(k)) {
                        map.put(k, Boolean.parseBoolean(kv[1].trim()));
                    }
                }
            }
        }
        return map;
    }

    private String encodeBooleanMap(Map<String, Boolean> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Boolean> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":").append(Boolean.TRUE.equals(e.getValue()));
        }
        return sb.append('}').toString();
    }

    private Map<String, Long> decodeLongMap(String raw) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return map;
        String trimmed = raw.trim();
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
            for (String part : trimmed.split(",")) {
                int sep = part.lastIndexOf(':');
                if (sep > 0) {
                    String k = part.substring(0, sep).trim().replaceAll("^\"|\"$", "");
                    try {
                        map.put(k, Long.parseLong(part.substring(sep + 1).trim()));
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        return map;
    }

    private String encodeLongMap(Map<String, Long> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Long> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey().replace("\"", "")).append("\":").append(e.getValue());
        }
        return sb.append('}').toString();
    }

    private String encodeFriendPending(String codeHash, String label, long at) {
        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("codeHash", codeHash);
        pending.put("label", label);
        pending.put("at", at);
        pending.put("attempts", 0);
        pending.put("lockedUntil", 0L);
        return encodeFriendPending(pending);
    }

    private String encodeFriendPending(Map<String, Object> pending) {
        long at = pending.get("at") instanceof Number n ? n.longValue() : System.currentTimeMillis();
        String label = String.valueOf(pending.getOrDefault("label", ""));
        if (Boolean.TRUE.equals(pending.get("legacy")) && pending.get("code") != null) {
            return pending.get("code") + "|" + at + "|" + label;
        }
        Object hash = pending.get("codeHash") != null ? pending.get("codeHash") : pending.get("code");
        int attempts = pending.get("attempts") instanceof Number n ? n.intValue() : 0;
        long lockedUntil = pending.get("lockedUntil") instanceof Number n ? n.longValue() : 0L;
        String encodedLabel = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(label.getBytes(StandardCharsets.UTF_8));
        return "v2|" + hash + "|" + at + "|" + encodedLabel + "|" + attempts + "|" + lockedUntil;
    }

    private Map<String, Object> decodeFriendPending(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] parts = raw.split("\\|", 6);
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            if ("v2".equals(parts[0]) && parts.length >= 6) {
                m.put("codeHash", parts[1]);
                m.put("at", Long.parseLong(parts[2]));
                m.put("label", new String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8));
                m.put("attempts", parseIntSafe(parts[4]));
                m.put("lockedUntil", parseLongSafe(parts[5]));
                return m;
            }
            if (parts.length >= 3) {
                m.put("code", parts[0]);
                m.put("at", Long.parseLong(parts[1]));
                m.put("label", parts[2]);
                m.put("attempts", 0);
                m.put("lockedUntil", 0L);
                m.put("legacy", true);
                return m;
            }
            return null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static int parseIntSafe(String value) {
        try { return Integer.parseInt(value); } catch (RuntimeException ex) { return 0; }
    }

    private static long parseLongSafe(String value) {
        try { return Long.parseLong(value); } catch (RuntimeException ex) { return 0L; }
    }

    private Map<String, Object> sanitizeFriendPending(String raw) {
        Map<String, Object> pending = decodeFriendPending(raw);
        if (pending == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", pending.get("label"));
        m.put("at", pending.get("at"));
        return m;
    }

    // ---------- Accountability friends (real invitation workflow) ----------

    @Transactional
    public Map<String, Object> inviteFriend(AppUser inviter, String rawEmail) {
        return inviteFriend(inviter, rawEmail, null);
    }

    @Transactional
    public Map<String, Object> inviteFriend(AppUser inviter, String rawEmail, String baseUrlOverride) {
        String email = normalizeEmail(rawEmail);
        String inviterEmail = normalizeEmail(inviter.getEmail());
        validateEmail(email);
        if (email.equalsIgnoreCase(inviterEmail)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot invite yourself.");
        }

        Instant now = Instant.now();
        for (EmailInvitation old : emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(inviter.getId())) {
            if (old.getInviteeEmail().equalsIgnoreCase(email)
                    && EmailInvitation.isOpen(old.getStatus())
                    && (old.getTokenExpiresAt() == null || !old.getTokenExpiresAt().isAfter(now))) {
                old.setStatus(EmailInvitation.Status.EXPIRED);
                old.setRespondedAt(now);
                emailInviteRepo.save(old);
            }
        }
        boolean emailPairExists = emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(inviter.getId()).stream()
                .anyMatch(old -> old.getInviteeEmail().equalsIgnoreCase(email)
                        && (EmailInvitation.isOpen(old.getStatus())
                        || old.getStatus() == EmailInvitation.Status.ACCEPTED));
        boolean reverseEmailPairExists = emailInviteRepo
                .findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(inviterEmail).stream()
                .anyMatch(old -> old.getInviter().getEmail().equalsIgnoreCase(email)
                        && (old.getStatus() == EmailInvitation.Status.ACCEPTED
                        || (EmailInvitation.isOpen(old.getStatus())
                        && old.getTokenExpiresAt() != null && old.getTokenExpiresAt().isAfter(now))));
        Optional<AppUser> existing = findUserByEmail(email);
        List<FriendInvitation.Status> activeFriends = List.of(
                FriendInvitation.Status.PENDING, FriendInvitation.Status.ACCEPTED);
        boolean friendPairExists = existing.isPresent()
                && (friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(
                        inviter.getId(), existing.get().getId(), activeFriends)
                    || friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(
                        existing.get().getId(), inviter.getId(), activeFriends));
        if (emailPairExists || reverseEmailPairExists || friendPairExists) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "An active invitation or connection with this person already exists. "
                    + "Remove the existing partner or cancel the pending invitation first.");
        }

        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        EmailInvitation inv = new EmailInvitation();
        inv.setInviter(inviter);
        inv.setInviteeEmail(email);
        inv.setTokenHash(hashResetToken(token));
        inv.setTokenExpiresAt(now.plus(7, ChronoUnit.DAYS));
        // Persist CREATED in its own transaction so the row (and a truthful FAILED/SENT
        // status) survives even if email delivery fails and this method rolls back.
        inv.setStatus(EmailInvitation.Status.CREATED);
        try {
            persistInvitation(inv);
        } catch (DataIntegrityViolationException conflict) {
            // A concurrent request for the same address won the race. History is never
            // overwritten or deleted; the caller is told to retry cleaning up first.
            throw new ApiException(HttpStatus.CONFLICT,
                    "An invitation for this address is already active. Remove the existing "
                    + "partner or cancel the pending invitation first.");
        }

        String link = resolvePublicBaseUrl(baseUrlOverride)
                + "/api/accountability/invite/action?token=" + token;
        if (!emailService.sendFriendInviteEmail(email, inviterEmail, link)) {
            updateInvitationStatus(inv, EmailInvitation.Status.FAILED);
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "Invitation email to " + email + " could not be sent, so no active "
                    + "invitation was created. Check the mail configuration and try again.");
        }
        updateInvitationStatus(inv, EmailInvitation.Status.SENT);

        UserPreferences prefs = getOrCreatePrefs(inviter);
        String currentMode = prefs.getPartnerMode() == null ? "" : prefs.getPartnerMode();
        boolean switchedMode = false;
        // Only auto-activate Friend mode when no Accountability mode is active yet.
        // If the user is already in Myself or TimeDelay mode, keep the current mode intact
        // until they complete the authorized mode switch.
        if (currentMode.isBlank()) {
            prefs.setPartnerMode("friend");
            prefs.setPartnerEmail(email);
            prefs.setRuleVersion(prefs.getRuleVersion() + 1);
            prefsRepo.save(prefs);
            switchedMode = true;
        } else if ("friend".equals(currentMode) && normalizeEmail(prefs.getPartnerEmail()).isBlank()) {
            prefs.setPartnerEmail(email);
            prefs.setRuleVersion(prefs.getRuleVersion() + 1);
            prefsRepo.save(prefs);
            switchedMode = true;
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("invited", true);
        res.put("email", email);
        res.put("status", "sent");
        res.put("modeChanged", switchedMode);
        res.put("message", switchedMode
                ? "Accountability Partner request sent to " + email + "."
                : "Accountability Partner request sent to " + email
                        + ". Your current mode stays active until the invitation is accepted and you authorize switching to Friend mode.");
        return res;
    }

    /** Commit an invitation insert independently of the surrounding transaction. */
    private void persistInvitation(EmailInvitation inv) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> emailInviteRepo.save(inv));
    }

    /** Commit a status change independently, so a later rollback cannot erase it. */
    private void updateInvitationStatus(EmailInvitation inv, EmailInvitation.Status next) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> {
            inv.setStatus(next);
            emailInviteRepo.save(inv);
        });
    }
    /** Public invite details for the emailed token link. Never mutates state. */
    @Transactional(readOnly = true)
    public Map<String, Object> emailInviteInfo(String rawToken) {
        EmailInvitation inv = findEmailInvite(rawToken);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("inviterEmail", inv.getInviter().getEmail());
        res.put("inviteeEmail", inv.getInviteeEmail());
        res.put("status", inv.getStatus().name().toLowerCase());
        res.put("expired", !inv.getTokenExpiresAt().isAfter(Instant.now()));
        return res;
    }

    /** Authenticated accept/reject of an email invitation. Token identifies the
        invite; the caller's account email must match the invited address. */
    @Transactional
    public Map<String, Object> respondEmailInvite(AppUser user, String rawToken, boolean accept) {
        EmailInvitation inv = findEmailInvite(rawToken);
        if (!inv.getInviteeEmail().equalsIgnoreCase(user.getEmail())) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "This invitation was sent to a different email address.");
        }
        if (inv.getInviter().getId().equals(user.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot respond to your own invitation.");
        }
        return decideEmailInvite(inv, user, accept);
    }

    /** Public, token-authorized action from the email confirmation page. */
    @Transactional
    public Map<String, Object> respondEmailInvitePublic(String rawToken, boolean accept) {
        EmailInvitation inv = findEmailInvite(rawToken);
        AppUser recipient = userRepo.findByEmail(inv.getInviteeEmail()).orElse(null);
        return decideEmailInvite(inv, recipient, accept);
    }

    private Map<String, Object> decideEmailInvite(EmailInvitation inv, AppUser recipient, boolean accept) {
        if (!EmailInvitation.isOpen(inv.getStatus())
                || inv.getTokenExpiresAt() == null
                || !inv.getTokenExpiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.CONFLICT, "This invitation has already been answered or expired.");
        }
        inv.setStatus(accept ? EmailInvitation.Status.ACCEPTED : EmailInvitation.Status.REJECTED);
        inv.setRespondedAt(Instant.now());
        emailInviteRepo.save(inv);
        if (accept) {
            configurePartner(inv.getInviter(), inv.getInviteeEmail());
            if (recipient != null) configurePartner(recipient, inv.getInviter().getEmail());
        }
        try {
            emailService.sendInviteDecisionEmail(inv.getInviter().getEmail(), inv.getInviteeEmail(), accept);
        } catch (Exception ignored) { }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("status", accept ? "accepted" : "rejected");
        res.put("email", inv.getInviteeEmail());
        return res;
    }

    /** Dashboard accept/reject for a signed-in user whose email matches the
        invited address (no token needed — identity is the logged-in account). */
    @Transactional
    public Map<String, Object> respondEmailInviteById(AppUser user, String id, boolean accept) {
        EmailInvitation inv = emailInviteRepo.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Invitation not found."));
        if (!inv.getInviteeEmail().equalsIgnoreCase(user.getEmail())) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "This invitation was sent to a different email address.");
        }
        if (!EmailInvitation.isOpen(inv.getStatus())
                || !inv.getTokenExpiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "This invitation is no longer valid.");
        }
        return decideEmailInvite(inv, user, accept);
    }

    private void configurePartner(AppUser user, String partnerEmail) {
        String normalized = normalizeEmail(partnerEmail);
        if (normalized.isEmpty() || normalized.equalsIgnoreCase(user.getEmail())) {
            return;
        }
        UserPreferences prefs = getOrCreatePrefs(user);
        String currentMode = prefs.getPartnerMode() == null ? "" : prefs.getPartnerMode();
        // Do not silently override an existing Myself/TimeDelay accountability mode when an
        // invite is accepted; the user must explicitly authorize switching modes.
        if ("myself".equals(currentMode) || "timedelay".equals(currentMode)) {
            return;
        }
        if ("friend".equals(currentMode) && !normalizeEmail(prefs.getPartnerEmail()).isBlank()
                && !normalized.equalsIgnoreCase(prefs.getPartnerEmail())) {
            return;
        }
        if (!"friend".equals(currentMode)
                || !normalized.equalsIgnoreCase(prefs.getPartnerEmail())) {
            prefs.setPartnerMode("friend");
            prefs.setPartnerEmail(normalized);
            prefs.setRuleVersion(prefs.getRuleVersion() + 1);
            prefsRepo.save(prefs);
        }
    }

    private String resolvePublicBaseUrl(String baseUrlOverride) {
        String configured = publicBaseUrl == null ? "" : publicBaseUrl.trim().replaceAll("/+$", "");
        if (!configured.isEmpty() && !configured.startsWith("http://localhost:") && !configured.equals("http://localhost")) {
            return configured;
        }
        if (baseUrlOverride != null && !baseUrlOverride.isBlank()) {
            return baseUrlOverride.trim().replaceAll("/+$", "");
        }
        return configured.isEmpty() ? "http://localhost:8080" : configured;
    }

    private EmailInvitation findEmailInvite(String rawToken) {
        String t = rawToken == null ? "" : rawToken.trim();
        if (t.isEmpty() || t.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid invitation link.");
        }
        EmailInvitation inv = emailInviteRepo.findByTokenHash(hashResetToken(t))
                .orElseThrow(() -> new ApiException(HttpStatus.GONE,
                        "Invitation link is invalid or has expired."));
        if (!EmailInvitation.isOpen(inv.getStatus())
                || inv.getTokenExpiresAt() == null
                || !inv.getTokenExpiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.GONE,
                    "This invitation is no longer valid (answered or expired).");
        }
        return inv;
    }

    private void acceptFriendship(AppUser inviter, AppUser invitee) {
        for (FriendInvitation existing : friendRepo.findByStatus(FriendInvitation.Status.PENDING)) {
            boolean pair = (existing.getInviter().getId().equals(inviter.getId())
                    && existing.getInvitee().getId().equals(invitee.getId()))
                    || (existing.getInviter().getId().equals(invitee.getId())
                    && existing.getInvitee().getId().equals(inviter.getId()));
            if (pair) {
                existing.setStatus(FriendInvitation.Status.ACCEPTED);
                existing.setRespondedAt(Instant.now());
                friendRepo.save(existing);
                return;
            }
        }
        List<FriendInvitation.Status> accepted = List.of(FriendInvitation.Status.ACCEPTED);
        if (friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(
                inviter.getId(), invitee.getId(), accepted)
                || friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(
                invitee.getId(), inviter.getId(), accepted)) return;
        FriendInvitation friendship = new FriendInvitation();
        friendship.setInviter(inviter);
        friendship.setInvitee(invitee);
        friendship.setStatus(FriendInvitation.Status.ACCEPTED);
        friendship.setRespondedAt(Instant.now());
        friendRepo.save(friendship);
    }

    /** Sent/received email invitations for the friends UI status display. */
    @Transactional(readOnly = true)
    public Map<String, Object> listEmailInvites(AppUser user) {
        List<Map<String, Object>> sent = new ArrayList<>();
        for (EmailInvitation inv : emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(user.getId())) {
            if (inv.getStatus() == EmailInvitation.Status.REVOKED) continue;
            // hide invites already covered by an active friend relationship so
            // the same email never appears as both Connected and Pending
            Optional<AppUser> other = userRepo.findByEmail(inv.getInviteeEmail());
            if (other.isPresent()) {
                String a = user.getId(), b = other.get().getId();
                List<FriendInvitation.Status> activeF = List.of(
                        FriendInvitation.Status.PENDING, FriendInvitation.Status.ACCEPTED);
                if (friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(a, b, activeF)
                        || friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(b, a, activeF)) {
                    continue;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", inv.getId());
            m.put("email", inv.getInviteeEmail());
            m.put("status", effectiveInviteStatus(inv));
            m.put("createdAt", inv.getCreatedAt().toString());
            sent.add(m);
        }
        List<Map<String, Object>> received = new ArrayList<>();
        for (EmailInvitation inv : emailInviteRepo
                .findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(user.getEmail())) {
            if (inv.getStatus() == EmailInvitation.Status.REVOKED) continue;
            String inviterId = inv.getInviter().getId(), inviteeId = user.getId();
            List<FriendInvitation.Status> activeFriends = List.of(
                    FriendInvitation.Status.PENDING, FriendInvitation.Status.ACCEPTED);
            if (friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(inviterId, inviteeId, activeFriends)
                    || friendRepo.existsByInviterIdAndInviteeIdAndStatusIn(inviteeId, inviterId, activeFriends)) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", inv.getId());
            m.put("fromEmail", inv.getInviter().getEmail());
            m.put("status", effectiveInviteStatus(inv));
            m.put("createdAt", inv.getCreatedAt().toString());
            received.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("sent", sent);
        res.put("received", received);
        return res;
    }

    /**
     * Reports the state a user actually sees. A still-open invitation whose token has
     * passed its expiry is surfaced as "expired" (instead of being hidden), so the UI can
     * show a real state rather than silently dropping the row or mislabelling it.
     */
    private static String effectiveInviteStatus(EmailInvitation inv) {
        boolean open = EmailInvitation.isOpen(inv.getStatus());
        boolean pastExpiry = inv.getTokenExpiresAt() == null || !inv.getTokenExpiresAt().isAfter(Instant.now());
        return open && pastExpiry ? "expired" : inv.getStatus().name().toLowerCase();
    }

    /** Dev-only cleanup: remove the caller's invitations/relationships that
        involve a given email. Disabled unless mindfort.dev-cleanup-enabled=true. */
    @Value("${mindfort.dev-cleanup-enabled:false}")
    private boolean devCleanupEnabled = false;

    @Transactional
    public Map<String, Object> devCleanupInvites(AppUser user, String rawEmail) {
        if (!devCleanupEnabled) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Not found.");
        }
        String email = normalizeEmail(rawEmail);
        int removed = 0;
        for (EmailInvitation inv : emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(user.getId())) {
            if (inv.getInviteeEmail().equalsIgnoreCase(email)) {
                emailInviteRepo.delete(inv);
                removed++;
            }
        }
        for (EmailInvitation inv : emailInviteRepo.findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(email)) {
            if (inv.getInviter().getId().equals(user.getId())) {
                emailInviteRepo.delete(inv);
                removed++;
            }
        }
        // friend relationships where the OTHER party has this email
        Optional<AppUser> other = userRepo.findByEmail(email);
        if (other.isPresent()) {
            String a = user.getId(), b = other.get().getId();
            for (FriendInvitation inv : friendRepo.findByStatus(FriendInvitation.Status.PENDING)) {
                boolean party = (inv.getInviter().getId().equals(a) && inv.getInvitee().getId().equals(b))
                        || (inv.getInvitee().getId().equals(a) && inv.getInviter().getId().equals(b));
                if (party) { friendRepo.delete(inv); removed++; }
            }
            for (FriendInvitation inv : friendRepo.findByStatus(FriendInvitation.Status.ACCEPTED)) {
                boolean party = (inv.getInviter().getId().equals(a) && inv.getInvitee().getId().equals(b))
                        || (inv.getInvitee().getId().equals(a) && inv.getInviter().getId().equals(b));
                if (party) { friendRepo.delete(inv); removed++; }
            }
            // clear partnerEmail if it points at this address
            prefsRepo.findById(user.getId()).ifPresent(p -> {
                if (email.equalsIgnoreCase(p.getPartnerEmail())) {
                    p.setPartnerEmail("");
                    if ("friend".equals(p.getPartnerMode())) p.setPartnerMode("");
                    prefsRepo.save(p);
                }
            });
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("removed", removed);
        return res;
    }

    @Transactional
    public Map<String, Object> revokeEmailInvite(AppUser user, String id) {
        EmailInvitation inv = emailInviteRepo.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Invitation not found."));
        if (!inv.getInviter().getId().equals(user.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Not your invitation.");
        }
        if (EmailInvitation.isOpen(inv.getStatus())) {
            inv.setStatus(EmailInvitation.Status.REVOKED);
            inv.setRespondedAt(Instant.now());
            emailInviteRepo.save(inv);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("revoked", true);
        return res;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listFriends(AppUser user) {
        Map<String, Object> res = new LinkedHashMap<>();
        List<Map<String, Object>> received = new ArrayList<>();
        for (FriendInvitation inv : friendRepo.findByInviteeIdAndStatusOrderByCreatedAtDesc(
                user.getId(), FriendInvitation.Status.PENDING)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", inv.getId());
            m.put("fromEmail", inv.getInviter().getEmail());
            m.put("createdAt", inv.getCreatedAt().toString());
            received.add(m);
        }
        List<Map<String, Object>> sent = new ArrayList<>();
        for (FriendInvitation inv : friendRepo.findByInviterIdAndStatusOrderByCreatedAtDesc(
                user.getId(), FriendInvitation.Status.PENDING)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", inv.getId());
            m.put("toEmail", inv.getInvitee().getEmail());
            m.put("createdAt", inv.getCreatedAt().toString());
            sent.add(m);
        }
        List<Map<String, Object>> friends = new ArrayList<>();
        for (FriendInvitation.Status st : List.of(FriendInvitation.Status.ACCEPTED)) {
            for (FriendInvitation inv : friendRepo.findByStatus(st)) {
                if (!inv.getInviter().getId().equals(user.getId())
                        && !inv.getInvitee().getId().equals(user.getId())) {
                    continue;
                }
                boolean outgoing = inv.getInviter().getId().equals(user.getId());
                AppUser other = outgoing ? inv.getInvitee() : inv.getInviter();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", inv.getId());
                m.put("email", other.getEmail());
                m.put("direction", outgoing ? "sent" : "received");
                m.put("since", (inv.getRespondedAt() != null ? inv.getRespondedAt() : inv.getCreatedAt()).toString());
                friends.add(m);
            }
        }
        res.put("received", received);
        res.put("sent", sent);
        res.put("friends", friends);
        return res;
    }

    @Transactional
    public Map<String, Object> respondToInvitation(AppUser user, String id, boolean accept) {
        FriendInvitation inv = friendRepo.findByIdAndInviteeId(id, user.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Invitation not found."));
        if (inv.getStatus() != FriendInvitation.Status.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, "This invitation has already been answered.");
        }
        inv.setStatus(accept ? FriendInvitation.Status.ACCEPTED : FriendInvitation.Status.REJECTED);
        inv.setRespondedAt(Instant.now());
        friendRepo.save(inv);
        if (accept) {
            configurePartner(inv.getInviter(), user.getEmail());
            configurePartner(user, inv.getInviter().getEmail());
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("accepted", accept);
        res.put("email", accept ? inv.getInviter().getEmail() : null);
        return res;
    }

    @Transactional
    public Map<String, Object> removeFriend(AppUser user, String id) {
        FriendInvitation inv = friendRepo.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Connection not found."));
        boolean party = inv.getInviter().getId().equals(user.getId())
                || inv.getInvitee().getId().equals(user.getId());
        if (!party) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Not your connection.");
        }
        AppUser other = inv.getInviter().getId().equals(user.getId()) ? inv.getInvitee() : inv.getInviter();

        // Cancelling a still-pending invitation is not a relationship removal.
        if (inv.getStatus() == FriendInvitation.Status.PENDING) {
            if (!inv.getInviter().getId().equals(user.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Only the sender can cancel this invitation.");
            }
            inv.setStatus(FriendInvitation.Status.REVOKED);
            inv.setRespondedAt(Instant.now());
            friendRepo.save(inv);
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("removed", true);
            return res;
        }
        if (inv.getStatus() == FriendInvitation.Status.REMOVED
                || inv.getStatus() == FriendInvitation.Status.REVOKED) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("removed", true);
            res.put("alreadyRemoved", true);
            return res;
        }

        // An active connection: while Uninstall Protection is locked, ending it requires the
        // partner's approval. The history row is retained (state REMOVAL_PENDING → REMOVED),
        // never deleted, so a removed partner can be invited again later.
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        boolean configuredPartner = other.getEmail().equalsIgnoreCase(normalizeEmail(prefs.getPartnerEmail()));
        if (isProtectionLocked(prefs) && configuredPartner) {
            inv.setStatus(FriendInvitation.Status.REMOVAL_PENDING);
            inv.setRespondedAt(Instant.now());
            friendRepo.save(inv);
            Map<String, Object> res = new LinkedHashMap<>(requestApproval(user,
                    "Remove Accountability Partner " + other.getEmail(), PARTNER_REMOVE_KEY,
                    ApprovalRequest.Action.PARTNER_REMOVE, other.getEmail(), "partner", null));
            res.put("removed", false);
            res.put("removalPending", true);
            return res;
        }

        // Protection inactive (documented recovery path): end the relationship now, but keep
        // the row in the REMOVED state for auditing instead of deleting it.
        inv.setStatus(FriendInvitation.Status.REMOVED);
        inv.setRespondedAt(Instant.now());
        friendRepo.save(inv);
        retireEmailInvites(user, other.getEmail());
        retireEmailInvites(other, user.getEmail());
        clearPartnerConfiguration(user, other.getEmail());
        clearPartnerConfiguration(other, user.getEmail());
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("removed", true);
        return res;
    }

    private void retireEmailInvites(AppUser inviter, String inviteeEmail) {
        if (inviteeEmail == null) return;
        for (EmailInvitation emailInvite : emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(inviter.getId())) {
            if (emailInvite.getInviteeEmail().equalsIgnoreCase(inviteeEmail)
                    && (EmailInvitation.isOpen(emailInvite.getStatus())
                    || emailInvite.getStatus() == EmailInvitation.Status.ACCEPTED)) {
                emailInvite.setStatus(EmailInvitation.Status.REVOKED);
                emailInvite.setRespondedAt(Instant.now());
                emailInviteRepo.save(emailInvite);
            }
        }
    }

    private void clearPartnerConfiguration(AppUser user, String partnerEmail) {
        if (partnerEmail == null) return;
        prefsRepo.findById(user.getId()).ifPresent(p -> {
            if (partnerEmail.equalsIgnoreCase(p.getPartnerEmail())) {
                p.setPartnerEmail("");
                if ("friend".equals(p.getPartnerMode())) p.setPartnerMode("");
                p.setRuleVersion(Math.max(1L, p.getRuleVersion()) + 1L);
                prefsRepo.save(p);
            }
        });
    }

    private void disconnectPartnerLink(AppUser user, String partnerEmail) {
        disconnectPartnerLink(user, partnerEmail, false);
    }

    /**
     * Ends the link between {@code user} and {@code partnerEmail} in both directions.
     * When {@code partnerApproved} is true the removal was authorized by the partner
     * themselves, so the "partner has active protection" guard is intentionally skipped.
     */
    private void disconnectPartnerLink(AppUser user, String partnerEmail, boolean partnerApproved) {
        String cleanPartner = normalizeEmail(partnerEmail);
        if (cleanPartner.isBlank()) return;
        AppUser partner = findUserByEmail(cleanPartner).orElse(null);
        if (partner != null) {
            UserPreferences otherPrefs = prefsRepo.findById(partner.getId()).orElse(null);
            if (otherPrefs != null && isProtectionLocked(otherPrefs) && !partnerApproved) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "The partner has active protection. They must authorize relationship removal themselves.");
            }
            for (FriendInvitation.Status st : List.of(FriendInvitation.Status.ACCEPTED,
                    FriendInvitation.Status.REMOVAL_PENDING)) {
                for (FriendInvitation invitation : friendRepo.findByStatus(st)) {
                    boolean pair = (invitation.getInviter().getId().equals(user.getId())
                            && invitation.getInvitee().getId().equals(partner.getId()))
                            || (invitation.getInvitee().getId().equals(user.getId())
                            && invitation.getInviter().getId().equals(partner.getId()));
                    if (pair) {
                        // Retain the row in the terminal REMOVED state (never delete) so the
                        // relationship can be re-invited later and history is preserved.
                        invitation.setStatus(FriendInvitation.Status.REMOVED);
                        invitation.setRespondedAt(Instant.now());
                        friendRepo.save(invitation);
                    }
                }
            }
            clearPartnerConfiguration(partner, user.getEmail());
        }
        retireEmailInvites(user, cleanPartner);
        if (partner != null) {
            retireEmailInvites(partner, user.getEmail());
        } else {
            for (EmailInvitation invitation : emailInviteRepo.findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(user.getEmail())) {
                if (invitation.getInviter().getEmail().equalsIgnoreCase(cleanPartner)
                        && (EmailInvitation.isOpen(invitation.getStatus())
                            || invitation.getStatus() == EmailInvitation.Status.ACCEPTED)) {
                    invitation.setStatus(EmailInvitation.Status.REVOKED);
                    invitation.setRespondedAt(Instant.now());
                    emailInviteRepo.save(invitation);
                }
            }
        }
    }

    @Transactional
    public Map<String, Object> removeAccountabilityPartner(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        String partnerEmail = normalizeEmail(prefs.getPartnerEmail());
        if (partnerEmail.isBlank()) {
            prefs.setPartnerMode("");
            prefs.setPartnerEmail("");
            prefs.setPendingFriendJson(null);
            prefsRepo.save(prefs);
            return Map.of("removed", true, "hadPartner", false);
        }

        // No accepted partner yet (only a pending invitation): the owner may cancel it
        // directly, because nothing is being taken away from an active partner.
        String acceptedPartner;
        try {
            acceptedPartner = trustedFriendEmail(user);
        } catch (ApiException notAccepted) {
            disconnectPartnerLink(user, partnerEmail);
            prefs.setPartnerMode("");
            prefs.setPartnerEmail("");
            prefs.setPendingFriendJson(null);
            prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
            prefsRepo.save(prefs);
            Map<String, Object> cancelled = new LinkedHashMap<>();
            cancelled.put("removed", true);
            cancelled.put("hadPartner", false);
            cancelled.put("cancelledPending", true);
            return cancelled;
        }

        // An accepted partner exists. Turning the Accountability Partner OFF now requires
        // that partner's approval: the relationship and any protection stay active until
        // they respond. This is enforced here, not in the UI.
        Map<String, Object> res = new LinkedHashMap<>(requestApproval(user,
                "Disable the Accountability Partner arrangement with " + acceptedPartner,
                PARTNER_REMOVE_KEY,
                ApprovalRequest.Action.PARTNER_REMOVE, acceptedPartner, "partner", null));
        res.put("removed", false);
        res.put("hadPartner", true);
        res.put("removalPending", true);
        return res;
    }

    /** Status of the outstanding Accountability-Partner removal request, for the owner to see. */
    @Transactional
    public Map<String, Object> partnerRemovalStatus(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        Map<String, Object> res = new LinkedHashMap<>(approvalStatus(user, PARTNER_REMOVE_KEY));
        res.put("hasPartner", !normalizeEmail(prefs.getPartnerEmail()).isBlank());
        res.put("partnerEmail", prefs.getPartnerEmail());
        return res;
    }

    /**
     * Documented recovery path for an inaccessible / abandoned partner account. It is only
     * available while Uninstall Protection is NOT active, so it can never be used to escape
     * an active protection period, and every use is audit-logged. The relationship row is
     * retained in the REMOVED state (never deleted).
     */
    @Transactional
    public Map<String, Object> recoverAccountabilityPartner(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        refreshExpiredProtection(prefs);
        String partnerEmail = normalizeEmail(prefs.getPartnerEmail());
        if (partnerEmail.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No Accountability Partner is configured.");
        }
        if (isProtectionLocked(prefs)) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Recovery is only available when Uninstall Protection is not active. "
                    + "Wait for the protection period to end, then retry.");
        }
        disconnectPartnerLink(user, partnerEmail, true);
        prefs.setPartnerMode("");
        prefs.setPartnerEmail("");
        prefs.setPendingFriendJson(null);
        prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
        prefsRepo.save(prefs);
        log.info("[MindFort Recovery] requester={} ended partnership with {} (protection inactive; audited)",
                EmailService.maskEmail(user.getEmail()), EmailService.maskEmail(partnerEmail));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("removed", true);
        res.put("hadPartner", true);
        res.put("recovered", true);
        return res;
    }

    // ---------- Trusted-friend approval requests (secure token flow) ----------

    private String trustedFriendEmail(AppUser user) {
        UserPreferences prefs = getOrCreatePrefs(user);
        String configured = normalizeEmail(prefs.getPartnerEmail());
        if (!"friend".equals(prefs.getPartnerMode()) || configured.isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, "No accepted accountability partner is configured.");
        }
        for (FriendInvitation inv : friendRepo.findByStatus(FriendInvitation.Status.ACCEPTED)) {
            if (inv.getInviter().getId().equals(user.getId())
                    && inv.getInvitee().getEmail().equalsIgnoreCase(configured)) return configured;
            if (inv.getInvitee().getId().equals(user.getId())
                    && inv.getInviter().getEmail().equalsIgnoreCase(configured)) return configured;
        }
        for (EmailInvitation inv : emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(user.getId())) {
            if (inv.getStatus() == EmailInvitation.Status.ACCEPTED
                    && inv.getInviteeEmail().equalsIgnoreCase(configured)) return configured;
        }
        for (EmailInvitation inv : emailInviteRepo
                .findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(user.getEmail())) {
            if (inv.getStatus() == EmailInvitation.Status.ACCEPTED
                    && inv.getInviter().getEmail().equalsIgnoreCase(configured)) return configured;
        }
        throw new ApiException(HttpStatus.CONFLICT,
                "The configured Accountability Partner has not accepted the invitation.");
    }

    @Transactional
    public Map<String, Object> requestApproval(AppUser requester, String featureLabel, String featureKey) {
        return requestApproval(requester, featureLabel, featureKey, null);
    }

    @Transactional
    public Map<String, Object> requestApproval(AppUser requester, String featureLabel, String featureKey, String baseUrlOverride) {
        return requestApproval(requester, featureLabel, featureKey, null, null, null, baseUrlOverride);
    }

    /**
     * Create a partner approval request for one specific action against one specific
     * resource. The stored {@code actionType}/{@code targetResourceId} make the approval
     * action- and resource-specific: an approval granted for one rule or one action can
     * never be replayed to authorize a different one. Only one request per feature key may
     * be pending; duplicates return the existing request instead of creating a second one.
     */
    @Transactional
    public Map<String, Object> requestApproval(AppUser requester, String featureLabel, String featureKey,
                                               ApprovalRequest.Action action, String targetResourceId,
                                               String targetResourceType, String baseUrlOverride) {
        String approverEmail = trustedFriendEmail(requester);
        if (approverEmail.equalsIgnoreCase(requester.getEmail())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose someone other than yourself.");
        }
        // Labels may embed a partner email address, so bound them rather than reject a
        // long-but-valid request (the stored column is length-limited anyway).
        String label = bound(featureLabel, MAX_LABEL_LENGTH);
        if (label == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid feature label.");
        }
        String key = featureKey == null ? "" : featureKey.trim();
        if (key.length() > MAX_FEATURE_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid feature key.");
        }
        Instant now = Instant.now();
        // Expire every stale PENDING row first: rejected, approved, executed, consumed and
        // expired requests must never count as pending, and an expired link cannot be reused.
        for (ApprovalRequest stale : approvalRepo.findByRequesterIdAndStatus(
                requester.getId(), ApprovalRequest.Status.PENDING)) {
            if (!stale.getExpiresAt().isAfter(now)) {
                stale.setStatus(ApprovalRequest.Status.EXPIRED);
                approvalRepo.save(stale);
            }
        }
        if (approvalRepo.countByRequesterIdAndStatusAndExpiresAtAfter(
                requester.getId(), ApprovalRequest.Status.PENDING, now) >= approvalMaxPending) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many pending approval requests. Wait for a response first.");
        }
        if (approvalRepo.countByRequesterIdAndCreatedAtAfter(requester.getId(),
                now.minus(Math.max(1, approvalRequestWindowMinutes), ChronoUnit.MINUTES))
                >= approvalMaxRequestsPerWindow) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many approval requests. Please wait before trying again.");
        }
        String boundedTargetId = bound(targetResourceId, 128);
        String boundedTargetType = bound(targetResourceType, 40);
        for (ApprovalRequest old : approvalRepo.findByRequesterIdAndFeatureKeyAndStatusInOrderByCreatedAtDesc(
                requester.getId(), key, List.of(ApprovalRequest.Status.PENDING))) {
            boolean sameAction = old.getActionType() == action
                    && Objects.equals(old.getTargetResourceId(), boundedTargetId)
                    && Objects.equals(old.getTargetResourceType(), boundedTargetType);
            if (sameAction) {
                // Reuse the existing pending request instead of emailing a duplicate.
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("pending", true);
                res.put("duplicate", true);
                res.put("status", "pending");
                res.put("expiresAt", old.getExpiresAt().toString());
                res.put("message", "An approval request is already pending for this action.");
                return res;
            }
            // A pending request for a different action on the same feature key is
            // superseded: only one live request per key, and approvals stay
            // action- and resource-specific.
            old.setStatus(ApprovalRequest.Status.EXPIRED);
            old.setFailureReason("superseded-by-new-request");
            approvalRepo.save(old);
        }

        String token = generateResetToken();
        ApprovalRequest req = new ApprovalRequest();
        req.setRequesterId(requester.getId());
        // approver_id is a legacy 36-char column; store a bounded synthetic id for
        // email-only partners (the real identity lives in approver_email). Writing the
        // full "email:<sha256>" string here overflowed the column and made every insert
        // fail at commit, so the emailed approval token was never stored.
        req.setApproverId(userRepo.findByEmail(approverEmail).map(AppUser::getId)
                .orElseGet(() -> "e:" + hashResetToken("approver:" + approverEmail).substring(0, 34)));
        req.setApproverEmail(approverEmail);
        req.setRequesterEmail(requester.getEmail());
        req.setFeatureLabel(label);
        req.setFeatureKey(key);
        req.setActionType(action);
        req.setTargetResourceId(boundedTargetId);
        req.setTargetResourceType(boundedTargetType);
        req.setTokenHash(hashResetToken(token));
        req.setExpiresAt(now.plus(Math.max(1, approvalExpiryHours), ChronoUnit.HOURS));
        approvalRepo.save(req);

        String link = resolvePublicBaseUrl(baseUrlOverride)
                + "/api/accountability/approve/action?token=" + token;
        String[] labels = approvalButtonLabels(action);
        if (!emailService.sendApprovalRequestEmail(approverEmail, requester.getEmail(), label, link,
                labels[0], labels[1])) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "Authorization email was not accepted by the SMTP service.");
        }
        log.info("[MindFort Approval] id={} action={} requester={} target={} created",
                req.getId(), action == null ? "GENERIC" : action.name(),
                EmailService.maskEmail(requester.getEmail()), req.getTargetResourceId());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("pending", true);
        res.put("status", "pending");
        res.put("expiresAt", req.getExpiresAt().toString());
        res.put("message", "Approval request sent to your Accountability Partner (" + approverEmail + ").");
        return res;
    }

    /** Button labels that name the exact action a partner is authorizing. */
    private static String[] approvalButtonLabels(ApprovalRequest.Action action) {
        if (action == null) return new String[]{"Accept", "Reject"};
        return switch (action) {
            case UNINSTALL_DISABLE -> new String[]{"Grant Access", "Reject Request"};
            case PARTNER_REMOVE -> new String[]{"Approve Removal", "Reject Removal"};
            case BLOCKLIST_DELETE -> new String[]{"Approve Deletion", "Reject Deletion"};
            case FEATURE_DISABLE -> new String[]{"Grant Access", "Reject Request"};
            case LOGOUT -> new String[]{"Approve Logout", "Keep Me Logged In"};
            case MODE_SWITCH -> new String[]{"Approve Mode Change", "Reject Mode Change"};
        };
    }

    private static String bound(String value, int max) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> approvalStatus(AppUser requester, String featureKey) {
        String key = featureKey == null ? "" : featureKey.trim();
        Instant now = Instant.now();
        List<ApprovalRequest> reqs = approvalRepo
                .findByRequesterIdAndFeatureKeyAndStatusInOrderByCreatedAtDesc(
                        requester.getId(), key,
                        List.of(ApprovalRequest.Status.PENDING, ApprovalRequest.Status.APPROVED,
                                ApprovalRequest.Status.EXECUTED, ApprovalRequest.Status.CONSUMED,
                                ApprovalRequest.Status.REJECTED, ApprovalRequest.Status.FAILED,
                                ApprovalRequest.Status.EXPIRED));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("status", "none");
        for (ApprovalRequest r : reqs) {
            if (r.getStatus() == ApprovalRequest.Status.PENDING && !r.getExpiresAt().isAfter(now)) {
                res.put("status", "expired");
                res.put("rawStatus", "expired");
                res.put("expiresAt", r.getExpiresAt().toString());
                break;
            }
            res.put("status", normalizedApprovalStatus(r.getStatus()));
            res.put("rawStatus", r.getStatus().name().toLowerCase());
            res.put("expiresAt", r.getExpiresAt().toString());
            if (r.getRespondedAt() != null) res.put("respondedAt", r.getRespondedAt().toString());
            if (r.getExecutedAt() != null) res.put("executedAt", r.getExecutedAt().toString());
            break;
        }
        return res;
    }

    /** Collapse the stored approval states into the four the owner sees in the UI. */
    private static String normalizedApprovalStatus(ApprovalRequest.Status status) {
        return switch (status) {
            case PENDING -> "pending";
            case APPROVED, EXECUTED, CONSUMED -> "approved";
            case REJECTED -> "rejected";
            case EXPIRED -> "expired";
            case FAILED -> "failed";
        };
    }

    @Transactional(readOnly = true)
    public Map<String, Object> approvalInfo(String token) {
        ApprovalRequest req = findByToken(token);
        if (req.getStatus() != ApprovalRequest.Status.PENDING
                || !req.getExpiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "This approval link is no longer valid.");
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("featureLabel", req.getFeatureLabel());
        res.put("requesterEmail", userRepo.findById(req.getRequesterId()).map(AppUser::getEmail).orElse("unknown"));
        res.put("expiresAt", req.getExpiresAt().toString());
        res.put("status", "pending");
        res.put("action", req.getActionType() == null ? null : req.getActionType().name());
        return res;
    }

    /**
     * Record the partner's decision. An approval is executed exactly once inside this
     * transaction (single-use: a non-PENDING row is rejected, so a replayed or duplicate
     * submission can never run the action twice). Rejections and expiries never execute.
     */
    @Transactional
    public Map<String, Object> respondToApproval(String token, boolean approve) {
        ApprovalRequest req = findByToken(token);
        if (req.getStatus() != ApprovalRequest.Status.PENDING
                || !req.getExpiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "This approval link is no longer valid.");
        }
        AppUser requester = userRepo.findById(req.getRequesterId())
                .orElseThrow(() -> new ApiException(HttpStatus.GONE, "Request no longer valid."));
        String configuredPartnerEmail;
        try {
            configuredPartnerEmail = trustedFriendEmail(requester);
        } catch (ApiException noPartner) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This authorization is no longer for the active partner.");
        }
        if (req.getApproverEmail() == null
                || !req.getApproverEmail().equalsIgnoreCase(configuredPartnerEmail)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This authorization is no longer for the active partner.");
        }
        req.setRespondedAt(Instant.now());
        if (!approve) {
            req.setStatus(ApprovalRequest.Status.REJECTED);
            approvalRepo.save(req);
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("decision", "rejected");
            res.put("executed", false);
            res.put("featureLabel", req.getFeatureLabel());
            return res;
        }
        // Approve: record the decision, then either run the exact stored action once or,
        // when a post-approval waiting period is configured, defer execution to a
        // server-side executeAfter timestamp. The requester's next API call completes it.
        req.setStatus(ApprovalRequest.Status.APPROVED);
        approvalRepo.save(req);
        int postApprovalWaitMinutes = effectiveFriendWaitMinutes(getOrCreatePrefs(requester));
        if (postApprovalWaitMinutes > 0) {
            Instant executeAfter = Instant.now().plus(postApprovalWaitMinutes, ChronoUnit.MINUTES);
            req.setExecuteAfter(executeAfter);
            // Keep the row usable until the deferred execution has had time to run.
            if (req.getExpiresAt().isBefore(executeAfter.plus(1, ChronoUnit.HOURS))) {
                req.setExpiresAt(executeAfter.plus(1, ChronoUnit.HOURS));
            }
            approvalRepo.save(req);
            log.info("[MindFort Approval] id={} action={} approved; execution deferred until {}",
                    req.getId(), req.getActionType(), executeAfter);
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("decision", "approved");
            res.put("executed", false);
            res.put("deferred", true);
            res.put("executeAfter", executeAfter.toString());
            res.put("status", "approved");
            res.put("featureLabel", req.getFeatureLabel());
            return res;
        }
        boolean executed;
        try {
            executeApprovedAction(req, requester);
            req.setStatus(ApprovalRequest.Status.EXECUTED);
            req.setExecutedAt(Instant.now());
            req.setFailureReason(null);
            executed = true;
        } catch (RuntimeException ex) {
            executed = false;
            req.setStatus(ApprovalRequest.Status.FAILED);
            req.setFailureReason(bound(ex.getClass().getSimpleName() + ": " + ex.getMessage(), 200));
            log.warn("[MindFort Approval] id={} action={} execution failed: {}",
                    req.getId(), req.getActionType(), ex.getClass().getSimpleName());
        }
        approvalRepo.save(req);
        log.info("[MindFort Approval] id={} action={} decision=approved executed={}",
                req.getId(), req.getActionType(), executed);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("decision", "approved");
        res.put("executed", executed);
        res.put("status", req.getStatus().name().toLowerCase());
        res.put("featureLabel", req.getFeatureLabel());
        return res;
    }

    /**
     * Apply the action an approval authorized. Only ever called for a live APPROVED row,
     * always with the stored action + target, so approval for one rule/action cannot be
     * redirected to another.
     */
    private void executeApprovedAction(ApprovalRequest req, AppUser requester) {
        ApprovalRequest.Action action = req.getActionType();
        if (action == null) {
            // Legacy generic disable: grant a short-lived authorisation for the key.
            String key = req.getFeatureKey() == null ? "" : req.getFeatureKey();
            myselfGrants.put(requester.getId() + ":" + key, System.currentTimeMillis() + 60_000L);
            return;
        }
        switch (action) {
            case PARTNER_REMOVE -> {
                String partnerEmail = req.getTargetResourceId();
                disconnectPartnerLink(requester, partnerEmail, true);
                UserPreferences prefs = getOrCreatePrefs(requester);
                if (partnerEmail == null || partnerEmail.isBlank()
                        || partnerEmail.equalsIgnoreCase(normalizeEmail(prefs.getPartnerEmail()))) {
                    prefs.setPartnerMode("");
                    prefs.setPartnerEmail("");
                    prefs.setPendingFriendJson(null);
                    prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
                    prefsRepo.save(prefs);
                }
            }
            case BLOCKLIST_DELETE -> {
                String ruleId = req.getTargetResourceId();
                if (ruleId == null || ruleId.isBlank()) {
                    throw new IllegalStateException("missing-rule-target");
                }
                BlockRule rule = ruleRepo.findById(ruleId)
                        .orElseThrow(() -> new IllegalStateException("rule-not-found"));
                if (!rule.getUser().getId().equals(requester.getId())) {
                    throw new IllegalStateException("rule-ownership-mismatch");
                }
                ruleRepo.delete(rule);
                bumpRuleVersion(requester);
            }
            case UNINSTALL_DISABLE -> {
                UserPreferences prefs = getOrCreatePrefs(requester);
                Map<String, Boolean> toggles = decodeBooleanMap(prefs.getTogglesJson());
                toggles.put("uninstall", false);
                prefs.setTogglesJson(encodeBooleanMap(toggles));
                prefs.setUninstallProtectionExpiresAt(Instant.now());
                prefs.setPendingSelfUninstallJson(null);
                prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
                prefsRepo.save(prefs);
            }
            case FEATURE_DISABLE -> {
                String key = req.getFeatureKey() == null ? "" : req.getFeatureKey();
                myselfGrants.put(requester.getId() + ":" + key, System.currentTimeMillis() + 60_000L);
            }
            case LOGOUT -> {
                // The stored target is the SHA-256 of the session token (never the raw
                // token). Delete exactly that session; other devices stay signed in.
                String sessionHash = req.getTargetResourceId();
                if (sessionHash == null || sessionHash.isBlank()) {
                    throw new IllegalStateException("missing-session-target");
                }
                boolean removed = false;
                for (UserSession sess : sessionRepo.findByUserId(requester.getId())) {
                    if (sessionHash.equals(sha256Hex(sess.getToken()))) {
                        sessionRepo.delete(sess);
                        removed = true;
                        break;
                    }
                }
                if (!removed) {
                    // The session already ended (expiry or another logout): the approved
                    // outcome is still satisfied, so record success rather than a failure.
                    log.info("[MindFort Approval] id={} logout: session already gone", req.getId());
                }
            }
            case MODE_SWITCH -> {
                // Applies only the partner-approved target mode; anything else is rejected
                // so an approval can never be replayed for a different mode.
                String target = req.getTargetResourceId();
                if (target == null || !VALID_PARTNER_MODES.contains(target)) {
                    throw new IllegalStateException("invalid-mode-target");
                }
                UserPreferences prefs = getOrCreatePrefs(requester);
                String prevEmail = normalizeEmail(prefs.getPartnerEmail());
                if (!"friend".equals(target) && !prevEmail.isBlank()) {
                    disconnectPartnerLink(requester, prevEmail, true);
                    prefs.setPartnerEmail("");
                    prefs.setPendingFriendJson(null);
                }
                prefs.setPartnerMode(target);
                prefs.setRuleVersion(Math.max(1L, prefs.getRuleVersion()) + 1L);
                prefsRepo.save(prefs);
            }
        }
    }

    /**
     * Executes every APPROVED request whose server-side waiting period has elapsed.
     * Called at the start of user-facing operations so deferred approvals complete
     * exactly once, with the stored action and target, regardless of refreshes,
     * restarts, or client clocks.
     */
    private void completeReadyApprovedActions(AppUser user) {
        Instant now = Instant.now();
        for (ApprovalRequest req : approvalRepo.findByRequesterIdAndStatusOrderByCreatedAtDesc(
                user.getId(), ApprovalRequest.Status.APPROVED)) {
            if (req.getExecuteAfter() != null && req.getExecuteAfter().isAfter(now)) continue;
            try {
                executeApprovedAction(req, user);
                req.setStatus(ApprovalRequest.Status.EXECUTED);
                req.setExecutedAt(now);
                req.setFailureReason(null);
            } catch (RuntimeException ex) {
                req.setStatus(ApprovalRequest.Status.FAILED);
                req.setFailureReason(bound(ex.getClass().getSimpleName() + ": " + ex.getMessage(), 200));
                log.warn("[MindFort Approval] id={} action={} deferred execution failed: {}",
                        req.getId(), req.getActionType(), ex.getClass().getSimpleName());
            }
            approvalRepo.save(req);
        }
    }

    /**
     * True when an ACCEPTED partner link already exists between {@code user} and
     * {@code partnerEmail} (FriendInvitation or EmailInvitation, either direction).
     * Used to gate Myself -> Friend so the mode can only be entered with a partner
     * who has actually accepted.
     */
    private boolean hasAcceptedPartnership(AppUser user, String partnerEmail) {
        String email = normalizeEmail(partnerEmail);
        if (email.isEmpty()) return false;
        for (FriendInvitation inv : friendRepo.findByStatus(FriendInvitation.Status.ACCEPTED)) {
            boolean pair = (inv.getInviter().getId().equals(user.getId())
                    && inv.getInvitee().getEmail().equalsIgnoreCase(email))
                    || (inv.getInvitee().getId().equals(user.getId())
                    && inv.getInviter().getEmail().equalsIgnoreCase(email));
            if (pair) return true;
        }
        for (EmailInvitation inv : emailInviteRepo.findByInviterIdOrderByCreatedAtDesc(user.getId())) {
            if (inv.getStatus() == EmailInvitation.Status.ACCEPTED
                    && inv.getInviteeEmail().equalsIgnoreCase(email)) return true;
        }
        for (EmailInvitation inv : emailInviteRepo
                .findByInviteeEmailIgnoreCaseOrderByCreatedAtDesc(user.getEmail())) {
            if (inv.getStatus() == EmailInvitation.Status.ACCEPTED
                    && inv.getInviter().getEmail().equalsIgnoreCase(email)) return true;
        }
        return false;
    }

    /**
     * Idempotent "the partner already approved; proceed" hook kept for the device/client
     * flow. Reports success for an approval that has already been executed, and never runs
     * an action twice.
     */
    @Transactional
    public boolean consumeApproval(AppUser requester, String featureKey) {
        String key = featureKey == null ? "" : featureKey.trim();
        Instant now = Instant.now();
        List<ApprovalRequest> rows = approvalRepo
                .findByRequesterIdAndFeatureKeyAndStatusInOrderByCreatedAtDesc(
                        requester.getId(), key,
                        List.of(ApprovalRequest.Status.APPROVED, ApprovalRequest.Status.EXECUTED,
                                ApprovalRequest.Status.CONSUMED));
        for (ApprovalRequest r : rows) {
            if (!r.getExpiresAt().isAfter(now)) continue;
            if (r.getStatus() == ApprovalRequest.Status.APPROVED) {
                // A post-approval waiting period is authoritative: do not execute early.
                if (r.getExecuteAfter() != null && r.getExecuteAfter().isAfter(now)) continue;
                r.setStatus(ApprovalRequest.Status.EXECUTED);
                r.setExecutedAt(now);
                try {
                    executeApprovedAction(r, requester);
                } catch (RuntimeException ex) {
                    r.setStatus(ApprovalRequest.Status.FAILED);
                    r.setFailureReason(bound(ex.getClass().getSimpleName(), 200));
                    approvalRepo.save(r);
                    continue;
                }
                approvalRepo.save(r);
            }
            myselfGrants.put(requester.getId() + ":" + key, System.currentTimeMillis() + 60_000L);
            return true;
        }
        return false;
    }

    private ApprovalRequest findByToken(String token) {
        String t = token == null ? "" : token.trim();
        if (t.isEmpty() || t.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid approval token.");
        }
        return approvalRepo.findByTokenHash(hashResetToken(t))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Approval link not found."));
    }


    // ---------- Device pairing (extension auth) ----------

    private static final long PAIR_TTL_MS = 5 * 60 * 1000;

    @Transactional
    public Map<String, Object> createPairCode(AppUser user) {
        pairCodes.values().removeIf(exp -> exp[0] < System.currentTimeMillis());
        String code;
        do { code = String.format("%08d", Math.abs(random.nextInt(100000000))); }
        while (pairCodes.containsKey(code));
        pairCodes.put(code, new long[]{System.currentTimeMillis() + PAIR_TTL_MS});
        pairUsers.put(code, user.getId());
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("code", code);
        res.put("expiresInSeconds", 300);
        return res;
    }

    @Transactional
    public Map<String, Object> redeemPairCode(String code) {
        String c = code == null ? "" : code.trim();
        long[] exp = pairCodes.remove(c);
        String uid = pairUsers.remove(c);
        if (exp == null || uid == null || exp[0] < System.currentTimeMillis()) {
            throw new ApiException(HttpStatus.GONE, "Pairing code expired or invalid. Generate a new one.");
        }
        AppUser user = userRepo.findById(uid)
                .orElseThrow(() -> new ApiException(HttpStatus.GONE, "Account no longer exists."));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("token", createSession(user));
        res.put("user", sanitizeUser(user));
        return res;
    }
}
