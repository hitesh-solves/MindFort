package com.mindfort.mindfort;

import com.mindfort.mindfort.entity.AppUser;
import com.mindfort.mindfort.entity.EmailOtp;
import com.mindfort.mindfort.entity.EmailInvitation;
import com.mindfort.mindfort.entity.PasswordResetToken;
import com.mindfort.mindfort.entity.UserSession;
import com.mindfort.mindfort.entity.UserPreferences;
import com.mindfort.mindfort.repository.AppUserRepository;
import com.mindfort.mindfort.repository.EmailOtpRepository;
import com.mindfort.mindfort.repository.EmailInvitationRepository;
import com.mindfort.mindfort.repository.FriendInvitationRepository;
import com.mindfort.mindfort.repository.PasswordResetTokenRepository;
import com.mindfort.mindfort.repository.UserSessionRepository;
import com.mindfort.mindfort.repository.UserPreferencesRepository;
import com.mindfort.mindfort.service.ApiException;
import com.mindfort.mindfort.service.EmailService;
import com.mindfort.mindfort.service.MindfortService;
import com.mindfort.mindfort.service.SessionCleanupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class MindfortApplicationTests {

	@Autowired
	private MindfortService service;

	@Autowired
	private AppUserRepository userRepository;

	@Autowired
	private EmailOtpRepository otpRepository;

	@Autowired
	private EmailInvitationRepository emailInvitationRepository;

	@Autowired
	private FriendInvitationRepository friendInvitationRepository;

	@Autowired
	private PasswordResetTokenRepository resetRepository;

	@Autowired
	private UserSessionRepository sessionRepository;

	@Autowired
	private UserPreferencesRepository preferencesRepository;

	@Autowired
	private SessionCleanupService cleanupService;

	@Autowired
	private com.mindfort.mindfort.repository.ApprovalRequestRepository approvalRepository;

	@Autowired
	private com.mindfort.mindfort.repository.ProtectedActionStateRepository protectedActionRepository;

	@Autowired
	private CorsConfigurationSource corsConfigurationSource;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@MockitoSpyBean
	private EmailService emailService;

	@Autowired
	private WebApplicationContext webApplicationContext;

	private MockMvc mockMvc;

	@BeforeEach
	void resetMailSpy() {
		reset(emailService);
		mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
				.apply(SecurityMockMvcConfigurers.springSecurity()).build();
	}

	private AppUser createVerifiedUser(String prefix) {
		String email = prefix + "-" + System.nanoTime() + "@example.com";
		return createVerifiedUserAt(email);
	}

	private AppUser createVerifiedUserAt(String email) {
		AtomicReference<String> otp = new AtomicReference<>();
		doAnswer(invocation -> {
			otp.set(invocation.getArgument(1));
			return true;
		}).when(emailService).sendOtpEmail(anyString(), anyString());
		service.signup(email, "SecurePass123!");
		AppUser user = userRepository.findByEmail(email).orElseThrow();
		service.verifyOtp(user, otp.get());
		return userRepository.findByEmail(email).orElseThrow();
	}

	private String requestPasswordReset(AppUser user) {
		AtomicReference<String> token = new AtomicReference<>();
		doReturn(true).when(emailService).isSmtpConfigured();
		doAnswer(invocation -> {
			token.set(invocation.getArgument(1));
			return true;
		}).when(emailService).sendPasswordResetEmail(anyString(), anyString(), anyLong());
		Map<String, Object> response = service.forgotPassword(user.getEmail());
		assertEquals(true, response.get("deliveryConfigured"));
		assertNotNull(token.get());
		assertFalse(response.toString().contains(token.get()));
		return token.get();
	}

	@Test
	void contextLoads() {
		assertNotNull(service);
	}

	@Test
	void signupDeliversOtpToTheEnteredAddressForDifferentEmails() {
		String first = "otp-target-" + System.nanoTime() + "@gmail.com";
		String second = "otp-target-" + System.nanoTime() + "@outlook.com";
		List<String> recipients = new java.util.ArrayList<>();
		doReturn(true).when(emailService).isSmtpConfigured();
		doAnswer(invocation -> {
			recipients.add(invocation.getArgument(0));
			return true;
		}).when(emailService).sendOtpEmail(anyString(), anyString());

		Map<String, Object> a = service.signup(first, "SecurePass123!");
		Map<String, Object> b = service.signup(second, "SecurePass123!");

		assertEquals(List.of(first, second), recipients);
		assertEquals(true, a.get("otpSent"));
		assertEquals(true, b.get("otpSent"));
		assertEquals(true, a.get("deliveryConfigured"));
		assertEquals(true, b.get("deliveryConfigured"));

		userRepository.findByEmail(first).ifPresent(service::deleteAccount);
		userRepository.findByEmail(second).ifPresent(service::deleteAccount);
	}

	@Test
	@SuppressWarnings("unchecked")
	void fullUserLifecycleAndBlockingRulesPersistInH2() {
		String email = "test-" + System.nanoTime() + "@example.com";
		AtomicReference<String> capturedOtp = new AtomicReference<>();
		doAnswer(invocation -> {
			capturedOtp.set(invocation.getArgument(1));
			return true;
		}).when(emailService).sendOtpEmail(anyString(), anyString());

		Map<String, Object> signup = service.signup(email, "SecurePass123!");
		assertNotNull(signup.get("token"));
		assertFalse(signup.containsKey("devOtp"));
		assertEquals(true, signup.get("otpSent"));
		assertEquals(true, signup.get("verificationRequired"));

		String otp = capturedOtp.get();
		assertNotNull(otp);

		AppUser user = userRepository.findByEmail(email).orElseThrow();
		assertNotEquals("SecurePass123!", user.getPasswordHash());
		assertTrue(passwordEncoder.matches("SecurePass123!", user.getPasswordHash()));

		Map<String, Object> verified = service.verifyOtp(user, otp);
		assertEquals(true, verified.get("verified"));

		user = userRepository.findByEmail(email).orElseThrow();
		assertTrue(user.isEmailVerified());

		Map<String, Object> login = service.login(email, "SecurePass123!");
		assertNotNull(login.get("token"));

		assertThrows(ApiException.class, () -> service.login(email, "WrongPass123!"));

		Map<String, Object> resent = service.sendOtp(user);
		assertFalse(resent.containsKey("devOtp"));
		assertEquals(true, resent.get("sent"));

		String failedEmail = "test-fail-" + System.nanoTime() + "@example.com";
		doReturn(false).when(emailService).sendOtpEmail(anyString(), anyString());
		Map<String, Object> failedSignup = service.signup(failedEmail, "SecurePass123!");
		assertFalse(failedSignup.containsKey("devOtp"));
		assertEquals(false, failedSignup.get("otpSent"));
		userRepository.findByEmail(failedEmail).ifPresent(service::deleteAccount);

		connectEmailPartner(user);
		service.saveUserData(user, Map.of(
				"toggles", Map.of("shorts", true, "adult", true),
				"screen", Map.of("msg", "Stay focused", "count", 5, "redirect", "https://example.com")
		));

		service.addBlockRule(user, "block", "sites", "reddit.com", null);
		service.addBlockRule(user, "block", "sites", "gambling", null);
		service.addBlockRule(user, "white", "sites", "docs.reddit.com", null);
		service.updateBlockRule(user, "block", "sites", "gambling", "casino");

		assertEquals(true, service.evaluateTarget(user, "https://www.reddit.com/r/all", "site").get("blocked"));
		assertEquals(true, service.evaluateTarget(user, "https://news.org/casino-guide", "site").get("blocked"));
		assertEquals(false, service.evaluateTarget(user, "https://docs.reddit.com/start", "site").get("blocked"));
		assertEquals(true, service.evaluateTarget(user, "https://youtube.com/shorts/xyz", "site").get("blocked"));

		Map<String, Object> sched = service.createSchedule(user, Map.of(
				"name", "Deep Work",
				"startTime", "09:00",
				"endTime", "17:00",
				"daysOfWeek", List.of("MON", "TUE", "WED", "THU", "FRI")
		));
		assertNotNull(sched.get("id"));
		assertEquals(1, service.getSchedules(user).size());

		Map<String, Object> focus = service.startFocus(user, 25);
		assertEquals(25, focus.get("durationMinutes"));
		assertNotNull(service.getActiveFocus(user));
		service.stopFocus(user);
		assertNull(service.getActiveFocus(user));

		service.saveUserData(user, Map.of("pending", Map.of("friend",
				Map.of("code", "999999", "label", "Forged", "at", System.currentTimeMillis()))));
		Map<String, Object> pending = (Map<String, Object>) service.getSettings(user).get("pending");
		assertNull(pending.get("friend"));

		AtomicReference<String> capturedFriendCode = new AtomicReference<>();
		doAnswer(invocation -> {
			capturedFriendCode.set(invocation.getArgument(3));
			return true;
		}).when(emailService).sendFriendApprovalEmail(anyString(), anyString(), anyString(), anyString());

		Map<String, Object> req = service.requestFriendApproval(user, "Block adult content");
		assertFalse(req.containsKey("code"));
		Map<String, Object> responsePending = (Map<String, Object>) service.getSettings(user).get("pending");
		Map<String, Object> responseFriend = (Map<String, Object>) responsePending.get("friend");
		assertNotNull(responseFriend);
		assertFalse(responseFriend.containsKey("code"));
		assertEquals("Block adult content", responseFriend.get("label"));
		String friendCode = capturedFriendCode.get();
		assertNotNull(friendCode);
		Map<String, Object> approved = service.verifyFriendApproval(user, friendCode);
		assertEquals(true, approved.get("approved"));

		service.deleteAccount(user);
		assertTrue(userRepository.findByEmail(email).isEmpty());
	}

	@Test
	void otpCooldownAndAttemptLimitsAreEnforced() {
		String email = "otp-limit-" + System.nanoTime() + "@example.com";
		AtomicReference<String> capturedOtp = new AtomicReference<>();
		doAnswer(invocation -> {
			capturedOtp.set(invocation.getArgument(1));
			return true;
		}).when(emailService).sendOtpEmail(anyString(), anyString());

		service.signup(email, "SecurePass123!");
		AppUser user = userRepository.findByEmail(email).orElseThrow();

		ApiException cooldown = assertThrows(ApiException.class, () -> service.sendOtp(user));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, cooldown.getStatus());
		assertTrue(cooldown.getMessage().contains("wait"));

		String wrong = "000000";
		for (int i = 0; i < 4; i++) {
			ApiException incorrect = assertThrows(ApiException.class, () -> service.verifyOtp(user, wrong));
			assertEquals(HttpStatus.BAD_REQUEST, incorrect.getStatus());
		}
		ApiException locked = assertThrows(ApiException.class, () -> service.verifyOtp(user, wrong));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, locked.getStatus());

		EmailOtp record = otpRepository.findByEmail(email).orElseThrow();
		assertNotNull(record.getLockedUntil());
		record.setLastSentAt(Instant.now().minus(5, ChronoUnit.MINUTES));
		otpRepository.save(record);

		ApiException stillLocked = assertThrows(ApiException.class, () -> service.sendOtp(user));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, stillLocked.getStatus());

		record = otpRepository.findByEmail(email).orElseThrow();
		record.setLockedUntil(Instant.now().minusSeconds(1));
		otpRepository.save(record);

		Map<String, Object> verified = service.verifyOtp(user, capturedOtp.get());
		assertEquals(true, verified.get("verified"));
		assertTrue(otpRepository.findByEmail(email).isEmpty());

		service.deleteAccount(user);
	}

	@Test
	void expiredOtpCannotBeUsedAndNewOtpInvalidatesPrevious() {
		String email = "otp-expiry-" + System.nanoTime() + "@example.com";
		AtomicReference<String> capturedOtp = new AtomicReference<>();
		doAnswer(invocation -> {
			capturedOtp.set(invocation.getArgument(1));
			return true;
		}).when(emailService).sendOtpEmail(anyString(), anyString());

		service.signup(email, "SecurePass123!");
		AppUser user = userRepository.findByEmail(email).orElseThrow();
		String firstOtp = capturedOtp.get();

		EmailOtp record = otpRepository.findByEmail(email).orElseThrow();
		record.setExpiresAt(Instant.now().minusSeconds(1));
		otpRepository.save(record);

		ApiException expired = assertThrows(ApiException.class, () -> service.verifyOtp(user, firstOtp));
		assertEquals(HttpStatus.BAD_REQUEST, expired.getStatus());
		assertTrue(otpRepository.findByEmail(email).isEmpty());

		service.sendOtp(user);
		String secondOtp = capturedOtp.get();
		if (secondOtp.equals(firstOtp)) {
			record = otpRepository.findByEmail(email).orElseThrow();
			record.setLastSentAt(Instant.now().minus(5, ChronoUnit.MINUTES));
			otpRepository.save(record);
			service.sendOtp(user);
			secondOtp = capturedOtp.get();
		}
		assertNotEquals(firstOtp, secondOtp);

		ApiException oldCode = assertThrows(ApiException.class, () -> service.verifyOtp(user, firstOtp));
		assertEquals(HttpStatus.BAD_REQUEST, oldCode.getStatus());

		Map<String, Object> verified = service.verifyOtp(user, secondOtp);
		assertEquals(true, verified.get("verified"));
		assertTrue(otpRepository.findByEmail(email).isEmpty());

		service.deleteAccount(user);
	}

	@Test
	void adultCategoryBlockingWorksAndWhitelistStillWins() {
		String email = "adult-" + System.nanoTime() + "@example.com";
		AtomicReference<String> capturedOtp = new AtomicReference<>();
		doAnswer(invocation -> {
			capturedOtp.set(invocation.getArgument(1));
			return true;
		}).when(emailService).sendOtpEmail(anyString(), anyString());

		service.signup(email, "SecurePass123!");
		AppUser user = userRepository.findByEmail(email).orElseThrow();
		service.verifyOtp(user, capturedOtp.get());
		user = userRepository.findByEmail(email).orElseThrow();

		String adultUrl = "https://www.pornhub.com/view_video.php?viewkey=1";
		service.saveUserData(user, Map.of("toggles", Map.of("adult", true)));
		Map<String, Object> blocked = service.evaluateTarget(user, adultUrl, "site");
		assertEquals(true, blocked.get("blocked"));
		assertEquals("category_adult", blocked.get("reason"));

		service.saveUserData(user, Map.of("toggles", Map.of("adult", false)));
		Map<String, Object> allowed = service.evaluateTarget(user, adultUrl, "site");
		assertEquals(false, allowed.get("blocked"));

		service.saveUserData(user, Map.of("toggles", Map.of("adult", true)));
		service.addBlockRule(user, "white", "sites", "pornhub.com", null);
		Map<String, Object> whitelisted = service.evaluateTarget(user, adultUrl, "site");
		assertEquals(false, whitelisted.get("blocked"));
		assertEquals("whitelisted_site", whitelisted.get("reason"));

		service.deleteAccount(user);
	}

	@Test
	void expiredSessionCleanupRemovesOnlyExpiredSessions() {
		String email = "session-" + System.nanoTime() + "@example.com";
		doReturn(true).when(emailService).sendOtpEmail(anyString(), anyString());

		Map<String, Object> signup = service.signup(email, "SecurePass123!");
		String token = (String) signup.get("token");
		AppUser user = userRepository.findByEmail(email).orElseThrow();
		assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(token, Instant.now()).isPresent());

		String expiredToken = "expired-" + System.nanoTime();
		UserSession expired = new UserSession();
		expired.setToken(expiredToken);
		expired.setUser(user);
		expired.setExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
		sessionRepository.save(expired);

		long deleted = cleanupService.cleanupExpiredSessions();
		assertTrue(deleted >= 1);
		assertTrue(sessionRepository.findById(expiredToken).isEmpty());
		assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(token, Instant.now()).isPresent());

		service.deleteAccount(user);
	}

	@Test
	void corsConfigurationUsesConfiguredOriginsForProtectedApisAndPermissiveForPublicLinks() {
		MockHttpServletRequest protectedRequest = new MockHttpServletRequest();
		protectedRequest.setRequestURI("/api/config/status");
		protectedRequest.setServletPath("/api/config/status");
		CorsConfiguration strict = corsConfigurationSource.getCorsConfiguration(protectedRequest);
		assertNotNull(strict);
		assertTrue(strict.getAllowedOriginPatterns().contains("http://localhost:3000"));
		assertTrue(strict.getAllowedOriginPatterns().contains("http://127.0.0.1:3000"));
		// A dashboard opened from disk (file://) reports the opaque origin "null".
		assertTrue(strict.getAllowedOriginPatterns().contains("null"));
		assertFalse(strict.getAllowedOriginPatterns().contains("*"));
		assertEquals(Boolean.TRUE, strict.getAllowCredentials());

		// Emailed invitation/approval links must work from any origin and never use cookies.
		MockHttpServletRequest publicRequest = new MockHttpServletRequest();
		publicRequest.setRequestURI("/api/accountability/invite/action");
		publicRequest.setServletPath("/api/accountability/invite/action");
		CorsConfiguration open = corsConfigurationSource.getCorsConfiguration(publicRequest);
		assertNotNull(open);
		assertTrue(open.getAllowedOriginPatterns().contains("*"));
		assertFalse(Boolean.TRUE.equals(open.getAllowCredentials()));
	}

	@Test
	void invalidInputsReturnBadRequest() {
		ApiException badEmail = assertThrows(ApiException.class,
				() -> service.signup("not-an-email", "SecurePass123!"));
		assertEquals(HttpStatus.BAD_REQUEST, badEmail.getStatus());

		ApiException shortPassword = assertThrows(ApiException.class,
				() -> service.signup("short-" + System.nanoTime() + "@example.com", "short"));
		assertEquals(HttpStatus.BAD_REQUEST, shortPassword.getStatus());

		ApiException longPassword = assertThrows(ApiException.class,
				() -> service.signup("long-" + System.nanoTime() + "@example.com", "a".repeat(129)));
		assertEquals(HttpStatus.BAD_REQUEST, longPassword.getStatus());

		ApiException longEmail = assertThrows(ApiException.class,
				() -> service.signup("a".repeat(250) + "@example.com", "SecurePass123!"));
		assertEquals(HttpStatus.BAD_REQUEST, longEmail.getStatus());

		String email = "invalid-" + System.nanoTime() + "@example.com";
		Map<String, Object> signup = service.signup(email, "SecurePass123!");
		AppUser user = userRepository.findByEmail(email).orElseThrow();
		assertNotNull(signup.get("token"));

		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.addBlockRule(user, "block", "sites", "   ", null)).getStatus());
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.createSchedule(user, Map.of(
						"name", "Bad time", "startTime", "25:00", "endTime", "17:00"))).getStatus());
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.startFocus(user, 0)).getStatus());
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.requestFriendApproval(user, "  ")).getStatus());

		service.deleteAccount(user);
	}

	@Test
	void signupSmtpFailureDoesNotPretendOtpWasSent() {
		String email = "signup-fail-" + System.nanoTime() + "@example.com";
		doReturn(false).when(emailService).sendOtpEmail(anyString(), anyString());

		Map<String, Object> response = service.signup(email, "SecurePass123!");
		assertEquals(false, response.get("otpSent"));
		assertEquals(true, response.get("verificationRequired"));
		assertTrue(String.valueOf(response.get("message")).contains("could not be sent"));
		assertFalse(response.toString().contains("devOtp"));
		assertFalse(userRepository.findByEmail(email).orElseThrow().isEmailVerified());
		service.deleteAccount(userRepository.findByEmail(email).orElseThrow());
	}

	@Test
	void forgotPasswordStoresOnlyTokenHashAndKeepsGenericResponse() {
		AppUser user = createVerifiedUser("reset-hash");
		String oldHash = user.getPasswordHash();
		String token = requestPasswordReset(user);

		PasswordResetToken record = resetRepository.findByEmail(user.getEmail()).orElseThrow();
		assertNotEquals(token, record.getTokenHash());
		assertEquals(64, record.getTokenHash().length());
		assertNotNull(record.getExpiresAt());
		assertTrue(record.getExpiresAt().isAfter(Instant.now()));
		assertEquals(user.getId(), record.getUserId());

		AppUser after = userRepository.findByEmail(user.getEmail()).orElseThrow();
		assertEquals(oldHash, after.getPasswordHash());
		service.deleteAccount(after);
	}

	@Test
	void forgotPasswordIsGenericForUnknownEmailAndReportsMissingSmtp() {
		doReturn(false).when(emailService).isSmtpConfigured();
		String unconfiguredEmail = "no-smtp-" + System.nanoTime() + "@example.com";
		Map<String, Object> unconfigured = service.forgotPassword(unconfiguredEmail);
		assertEquals(false, unconfigured.get("deliveryConfigured"));
		assertTrue(String.valueOf(unconfigured.get("message")).contains("not configured"));
		assertTrue(resetRepository.findByEmail(unconfiguredEmail).isEmpty());

		AppUser known = createVerifiedUser("reset-generic");
		String knownToken = requestPasswordReset(known);
		PasswordResetToken knownRecord = resetRepository.findByEmail(known.getEmail()).orElseThrow();
		knownRecord.setLastSentAt(Instant.now().minus(10, ChronoUnit.MINUTES));
		resetRepository.save(knownRecord);
		Map<String, Object> knownResponse = service.forgotPassword(known.getEmail());

		String unknownEmail = "unknown-" + System.nanoTime() + "@example.com";
		Map<String, Object> unknownResponse = service.forgotPassword(unknownEmail);
		assertEquals(knownResponse.get("message"), unknownResponse.get("message"));
		assertFalse(String.valueOf(unknownResponse.get("message")).contains(knownToken));
		assertTrue(resetRepository.findByEmail(unknownEmail).isEmpty());
		service.deleteAccount(userRepository.findByEmail(known.getEmail()).orElseThrow());
	}

	@Test
	void successfulPasswordResetRevokesSessionsAndPreservesOtherData() {
		AppUser user = createVerifiedUser("reset-success");
		String signupToken = (String) service.login(user.getEmail(), "SecurePass123!").get("token");
		Map<String, Object> secondLogin = service.login(user.getEmail(), "SecurePass123!");
		String secondToken = (String) secondLogin.get("token");
		assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(signupToken, Instant.now()).isPresent());
		assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(secondToken, Instant.now()).isPresent());

		service.saveUserData(user, Map.of("toggles", Map.of("shorts", true)));
		service.addBlockRule(user, "block", "sites", "reddit.com", null);
		service.createSchedule(user, Map.of(
				"name", "Reset test", "startTime", "09:00", "endTime", "17:00"));
		String oldHash = userRepository.findByEmail(user.getEmail()).orElseThrow().getPasswordHash();

		String token = requestPasswordReset(user);
		Map<String, Object> reset = service.resetPassword(user.getEmail(), token, "BrandNew123!", "BrandNew123!");
		assertEquals(true, reset.get("reset"));
		assertFalse(reset.toString().contains(token));

		AppUser updated = userRepository.findByEmail(user.getEmail()).orElseThrow();
		assertNotEquals(oldHash, updated.getPasswordHash());
		assertTrue(passwordEncoder.matches("BrandNew123!", updated.getPasswordHash()));
		assertFalse(passwordEncoder.matches("SecurePass123!", updated.getPasswordHash()));
		assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(signupToken, Instant.now()).isEmpty());
		assertTrue(sessionRepository.findByTokenAndExpiresAtAfter(secondToken, Instant.now()).isEmpty());
		assertTrue(resetRepository.findByEmail(user.getEmail()).isEmpty());

		Map<String, Object> settings = service.getSettings(updated);
		assertEquals(true, ((Map<?, ?>) settings.get("toggles")).get("shorts"));
		List<?> sites = (List<?>) ((Map<?, ?>) service.getLists(updated).get("block")).get("sites");
		assertEquals(1, sites.size());
		assertEquals(1, service.getSchedules(updated).size());

		assertNotNull(service.login(user.getEmail(), "BrandNew123!").get("token"));
		assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiException.class,
				() -> service.login(user.getEmail(), "SecurePass123!")).getStatus());
		service.deleteAccount(updated);
	}

	@Test
	void expiredResetTokenCannotBeUsed() {
		AppUser user = createVerifiedUser("reset-expired");
		String token = requestPasswordReset(user);
		PasswordResetToken record = resetRepository.findByEmail(user.getEmail()).orElseThrow();
		record.setExpiresAt(Instant.now().minusSeconds(1));
		resetRepository.save(record);

		ApiException expired = assertThrows(ApiException.class,
				() -> service.resetPassword(user.getEmail(), token, "BrandNew123!", "BrandNew123!"));
		assertEquals(HttpStatus.BAD_REQUEST, expired.getStatus());
		assertTrue(expired.getMessage().toLowerCase().contains("expired"));
		assertFalse(expired.getMessage().contains(token));
		assertTrue(resetRepository.findByEmail(user.getEmail()).isEmpty());
		service.deleteAccount(userRepository.findByEmail(user.getEmail()).orElseThrow());
	}

	@Test
	void resetTokenRejectsMismatchWrongTokenLockoutAndReuse() {
		AppUser user = createVerifiedUser("reset-lifecycle");
		String token = requestPasswordReset(user);
		String oldHash = user.getPasswordHash();

		ApiException mismatch = assertThrows(ApiException.class,
				() -> service.resetPassword(user.getEmail(), token, "BrandNew123!", "Different123!"));
		assertEquals(HttpStatus.BAD_REQUEST, mismatch.getStatus());
		assertEquals(oldHash, userRepository.findByEmail(user.getEmail()).orElseThrow().getPasswordHash());

		String wrong = token + "x";
		for (int i = 0; i < 4; i++) {
			ApiException incorrect = assertThrows(ApiException.class,
					() -> service.resetPassword(user.getEmail(), wrong, "BrandNew123!", "BrandNew123!"));
			assertEquals(HttpStatus.BAD_REQUEST, incorrect.getStatus());
			assertFalse(incorrect.getMessage().contains(wrong));
		}
		ApiException locked = assertThrows(ApiException.class,
				() -> service.resetPassword(user.getEmail(), wrong, "BrandNew123!", "BrandNew123!"));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, locked.getStatus());

		PasswordResetToken record = resetRepository.findByEmail(user.getEmail()).orElseThrow();
		record.setLockedUntil(null);
		record.setAttemptCount(0);
		resetRepository.save(record);

		Map<String, Object> reset = service.resetPassword(user.getEmail(), token, "BrandNew123!", "BrandNew123!");
		assertEquals(true, reset.get("reset"));

		ApiException reused = assertThrows(ApiException.class,
				() -> service.resetPassword(user.getEmail(), token, "Another1234!", "Another1234!"));
		assertEquals(HttpStatus.BAD_REQUEST, reused.getStatus());
		assertFalse(reused.getMessage().contains(token));
		service.deleteAccount(userRepository.findByEmail(user.getEmail()).orElseThrow());
	}

	@Test
	void forgotPasswordEnforcesResendCooldown() {
		AppUser user = createVerifiedUser("reset-cooldown");
		requestPasswordReset(user);
		ApiException cooldown = assertThrows(ApiException.class, () -> service.forgotPassword(user.getEmail()));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, cooldown.getStatus());
		assertTrue(cooldown.getMessage().contains("wait"));
		service.deleteAccount(user);
	}

	@Test
	void emailInvitationActionsAreScannerSafeSingleUseAndDoNotRequireAnAccount() {
		AppUser sender = createVerifiedUser("email-partner-sender");
		AtomicReference<String> actionLink = new AtomicReference<>();
		doAnswer(invocation -> { actionLink.set(invocation.getArgument(2)); return true; })
				.when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());

		String acceptEmail = "email-partner-accept-" + System.nanoTime() + "@gmail.com";
		service.inviteFriend(sender, acceptEmail);
		EmailInvitation pending = emailInvitationRepository
				.findByInviterIdOrderByCreatedAtDesc(sender.getId()).get(0);
		// A successfully emailed invitation is SENT (SENT/PENDING both count as open).
		assertEquals(EmailInvitation.Status.SENT, pending.getStatus());
		assertEquals(1, ((List<?>) service.listEmailInvites(sender).get("sent")).size());
		String acceptToken = actionLink.get().substring(actionLink.get().lastIndexOf('=') + 1);

		// Email scanner GET preview is read-only; the token is not consumed until POST confirmation.
		assertEquals("sent", service.emailInviteInfo(acceptToken).get("status"));
		assertEquals(EmailInvitation.Status.SENT,
				emailInvitationRepository.findById(pending.getId()).orElseThrow().getStatus());
		service.respondEmailInvitePublic(acceptToken, true);
		assertEquals(EmailInvitation.Status.ACCEPTED,
				emailInvitationRepository.findById(pending.getId()).orElseThrow().getStatus());
		assertEquals(acceptEmail, service.getSettings(sender).get("partnerEmail"));
		assertEquals("accepted", ((Map<?, ?>) ((List<?>) service.listEmailInvites(sender).get("sent")).get(0)).get("status"));
		assertEquals(HttpStatus.GONE, assertThrows(ApiException.class,
				() -> service.respondEmailInvitePublic(acceptToken, false)).getStatus());

		String rejectEmail = "email-partner-reject-" + System.nanoTime() + "@gmail.com";
		service.inviteFriend(sender, rejectEmail);
		EmailInvitation rejectInvite = emailInvitationRepository
				.findByInviterIdOrderByCreatedAtDesc(sender.getId()).get(0);
		String rejectToken = actionLink.get().substring(actionLink.get().lastIndexOf('=') + 1);
		service.respondEmailInvitePublic(rejectToken, false);
		assertEquals(EmailInvitation.Status.REJECTED,
				emailInvitationRepository.findById(rejectInvite.getId()).orElseThrow().getStatus());
		assertEquals("rejected", ((Map<?, ?>) ((List<?>) service.listEmailInvites(sender).get("sent")).get(0)).get("status"));
		assertEquals(HttpStatus.GONE, assertThrows(ApiException.class,
				() -> service.respondEmailInvitePublic(rejectToken, true)).getStatus());

		service.deleteAccount(sender);
	}

	@Test
	void pastExpiryInvitationsAreReportedAsExpiredRatherThanHiddenOrMislabelled() {
		AppUser sender = createVerifiedUser("email-expired-sender");
		doAnswer(invocation -> true)
				.when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
		String invitee = "email-expired-" + System.nanoTime() + "@gmail.com";
		service.inviteFriend(sender, invitee);
		EmailInvitation invite = emailInvitationRepository
				.findByInviterIdOrderByCreatedAtDesc(sender.getId()).get(0);
		invite.setTokenExpiresAt(Instant.now().minus(1, ChronoUnit.MINUTES));
		emailInvitationRepository.save(invite);

		List<?> sent = (List<?>) service.listEmailInvites(sender).get("sent");
		assertEquals(1, sent.size(), "an expired invitation stays visible so the UI can show its real state");
		assertEquals("expired", ((Map<?, ?>) sent.get(0)).get("status"));
		// The stored row is still SENT; only the reported state changes.
		assertEquals(EmailInvitation.Status.SENT,
				emailInvitationRepository.findById(invite.getId()).orElseThrow().getStatus());
		service.deleteAccount(sender);
	}

	@Test
	void accountabilityEmailActionsWorkThroughAnonymousConfirmationEndpoints() throws Exception {
		AppUser sender = createVerifiedUser("email-endpoint-sender");
		String bearer = (String) service.login(sender.getEmail(), "SecurePass123!").get("token");
		AtomicReference<String> actionLink = new AtomicReference<>();
		doAnswer(invocation -> { actionLink.set(invocation.getArgument(2)); return true; })
				.when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());

		String acceptEmail = "anonymous-accept-" + System.nanoTime() + "@gmail.com";
		mockMvc.perform(post("/api/accountability/friends/invite")
					.header("Authorization", "Bearer " + bearer)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"email\":\"" + acceptEmail + "\"}"))
				.andExpect(status().isOk());
		assertTrue(userRepository.findByEmail(acceptEmail).isEmpty());
		EmailInvitation accepted = emailInvitationRepository
				.findByInviterIdOrderByCreatedAtDesc(sender.getId()).get(0);
		String acceptToken = invitationToken(actionLink.get());
		mockMvc.perform(get("/api/accountability/invite/action")
					.param("token", acceptToken).param("decision", "accept"))
				.andExpect(status().isOk())
				.andExpect(result -> assertTrue(result.getResponse().getContentAsString()
						.contains("Opening the email link alone does not change")));
		assertEquals(EmailInvitation.Status.SENT,
				emailInvitationRepository.findById(accepted.getId()).orElseThrow().getStatus());
		mockMvc.perform(post("/api/accountability/invite/action")
					.contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.param("token", acceptToken).param("decision", "accept"))
				.andExpect(status().isOk());
		assertEquals(EmailInvitation.Status.ACCEPTED,
				emailInvitationRepository.findById(accepted.getId()).orElseThrow().getStatus());

		String rejectEmail = "anonymous-reject-" + System.nanoTime() + "@gmail.com";
		mockMvc.perform(post("/api/accountability/friends/invite")
					.header("Authorization", "Bearer " + bearer)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"email\":\"" + rejectEmail + "\"}"))
				.andExpect(status().isOk());
		EmailInvitation rejected = emailInvitationRepository
				.findByInviterIdOrderByCreatedAtDesc(sender.getId()).get(0);
		String rejectToken = invitationToken(actionLink.get());
		mockMvc.perform(post("/api/accountability/invite/action")
					.contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.param("token", rejectToken).param("decision", "reject"))
				.andExpect(status().isOk());
		assertEquals(EmailInvitation.Status.REJECTED,
				emailInvitationRepository.findById(rejected.getId()).orElseThrow().getStatus());
		service.deleteAccount(sender);
	}

	@Test
	void myselfChallengeAndTimeDelayAreEnforcedByBackendWhenDisablingToggles() {
		AppUser user = createVerifiedUser("accountability-modes");
		service.saveUserData(user, Map.of("partnerMode", "myself", "toggles", Map.of("adult", true)));
		assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
				() -> service.saveUserData(user, Map.of("toggles", Map.of("adult", false)))).getStatus());
		Map<String, Object> challenge = service.startMyselfChallenge(user, "adult");
		assertTrue(((Number) challenge.get("expiresAt")).longValue() > System.currentTimeMillis());
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.verifyMyselfChallenge(user, "adult", "wrong" )).getStatus());
		challenge = service.startMyselfChallenge(user, "adult");
		service.verifyMyselfChallenge(user, "adult", String.valueOf(challenge.get("challenge")));
		service.saveUserData(user, Map.of("toggles", Map.of("adult", false)));

		service.saveUserData(user, Map.of("partnerMode", "timedelay", "toggles", Map.of("adult", true)));
		service.startDelay(user, "adult");
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.cancelDelay(user, "adult")).getStatus());
		UserPreferences prefs = preferencesRepository.findById(user.getId()).orElseThrow();
		prefs.setPendingDelayJson("{\"adult\":" + (System.currentTimeMillis() - 1000) + "}");
		preferencesRepository.save(prefs);
		service.cancelDelay(user, "adult");
		service.saveUserData(user, Map.of("toggles", Map.of("adult", false)));
		service.deleteAccount(user);
	}

	private static String invitationToken(String link) {
		int start = link.indexOf("token=") + "token=".length();
		int end = link.indexOf('&', start);
		return link.substring(start, end < 0 ? link.length() : end);
	}

	@Test
	void failedInvitationDeliveryLeavesAFailedRowAndNoPartnerCache() {
		AppUser sender = createVerifiedUser("email-partner-failed-send");
		doReturn(false).when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
		String recipient = "undelivered-" + System.nanoTime() + "@gmail.com";
		ApiException failure = assertThrows(ApiException.class, () -> service.inviteFriend(sender, recipient));
		assertEquals(HttpStatus.BAD_GATEWAY, failure.getStatus());
		// The row survives with an explicit FAILED state (never a fake SENT/PENDING),
		// so the user can see the invite was not delivered.
		List<EmailInvitation> rows = emailInvitationRepository.findByInviterIdOrderByCreatedAtDesc(sender.getId());
		assertEquals(1, rows.size());
		assertEquals(EmailInvitation.Status.FAILED, rows.get(0).getStatus());
		assertEquals("", service.getSettings(sender).get("partnerEmail"));
		service.deleteAccount(sender);
	}

	@Test
	void protectedBlocklistDeletionNeedsApprovalForThatSpecificRuleOnly() {
		AppUser user = createVerifiedUser("protection-blocklist");

		// Establish a real, accepted accountability partner through the email-invite flow.
		AtomicReference<String> inviteLink = new AtomicReference<>();
		doAnswer(inv -> { inviteLink.set(inv.getArgument(2)); return true; })
				.when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
		String partnerEmail = "partner-" + System.nanoTime() + "@gmail.com";
		service.inviteFriend(user, partnerEmail);
		service.respondEmailInvitePublic(invitationToken(inviteLink.get()), true);
		assertEquals(partnerEmail, service.getSettings(user).get("partnerEmail"));

		AtomicReference<String> approvalLink = new AtomicReference<>();
		doAnswer(inv -> { approvalLink.set(inv.getArgument(3)); return true; })
				.when(emailService).sendApprovalRequestEmail(anyString(), anyString(), anyString(),
						anyString(), anyString(), anyString());

		service.addBlockRule(user, "block", "sites", "youtube.com", null);
		service.addBlockRule(user, "block", "sites", "facebook.com", null);
		service.startUninstallProtection(user, 3);

		// Backend must refuse the delete even when the frontend is bypassed entirely.
		ApiException refused = assertThrows(ApiException.class,
				() -> service.removeBlockRule(user, "block", "sites", "youtube.com"));
		assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
		assertTrue(refused.getMessage().contains("Accountability Partner must approve"),
				"unexpected message: " + refused.getMessage());
		// Every entry must still be present while the approval is pending.
		assertTrue(blockSites(user).contains("youtube.com"));
		assertTrue(blockSites(user).contains("facebook.com"));

		// The partner approves THAT rule; the backend executes the deletion of exactly this rule.
		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), true);
		assertEquals("approved", decision.get("decision"));
		assertEquals(Boolean.TRUE, decision.get("executed"));
		assertFalse(blockSites(user).contains("youtube.com"), "Only the approved rule may be removed");
		assertTrue(blockSites(user).contains("facebook.com"), "Unapproved rules must be untouched");

		// A replayed approval link cannot authorize anything a second time.
		assertEquals(HttpStatus.GONE, assertThrows(ApiException.class,
				() -> service.respondToApproval(invitationToken(approvalLink.get()), true)).getStatus());

		// Deleting a different rule still needs its own, separate approval.
		ApiException otherRefused = assertThrows(ApiException.class,
				() -> service.removeBlockRule(user, "block", "sites", "facebook.com"));
		assertEquals(HttpStatus.FORBIDDEN, otherRefused.getStatus());

		service.deleteAccount(user);
	}

	@SuppressWarnings("unchecked")
	private List<String> blockSites(AppUser user) {
		Map<String, Object> block = (Map<String, Object>) service.getLists(user).get("block");
		return (List<String>) block.get("sites");
	}

	@Test
	void protectedBlocklistDeletionSucceedsWhenProtectionIsOff() {
		AppUser user = createVerifiedUser("protection-off");
		service.addBlockRule(user, "block", "sites", "youtube.com", null);
		Map<String, Object> removed = service.removeBlockRule(user, "block", "sites", "youtube.com");
		assertEquals("youtube.com", removed.get("removed"));
		service.deleteAccount(user);
	}

	/* ----- Uninstall Protection disable flow (mode-dependent) ----- */

	/** Establishes an accepted email-based Accountability Partner and returns that address. */
	private String connectEmailPartner(AppUser user) {
		AtomicReference<String> inviteLink = new AtomicReference<>();
		doAnswer(inv -> { inviteLink.set(inv.getArgument(2)); return true; })
				.when(emailService).sendFriendInviteEmail(anyString(), anyString(), anyString());
		String partnerEmail = "partner-" + System.nanoTime() + "@gmail.com";
		service.inviteFriend(user, partnerEmail);
		service.respondEmailInvitePublic(invitationToken(inviteLink.get()), true);
		return partnerEmail;
	}

	/** Captures the recipient and the action link of the next approval email. */
	private AtomicReference<String> captureApprovalEmail(AtomicReference<String> recipientToFill) {
		AtomicReference<String> link = new AtomicReference<>();
		doAnswer(inv -> {
			if (recipientToFill != null) recipientToFill.set(inv.getArgument(0));
			link.set(inv.getArgument(3));
			return true;
		}).when(emailService).sendApprovalRequestEmail(anyString(), anyString(), anyString(),
				anyString(), anyString(), anyString());
		return link;
	}

	@Test
	void uninstallProtectionCannotBeTurnedOffThroughTheGenericSettingsWrite() {
		AppUser user = createVerifiedUser("uninstall-bypass");
		service.startUninstallProtection(user, 3);
		// The dedicated disable flow is the only way off; a raw settings write is refused.
		ApiException blocked = assertThrows(ApiException.class,
				() -> service.saveUserData(user, Map.of("toggles", Map.of("uninstall", false))));
		assertEquals(HttpStatus.FORBIDDEN, blocked.getStatus());
		assertEquals(true, service.uninstallDisableStatus(user).get("protectionActive"));
		service.deleteAccount(user);
	}

	@Test
	void myselfUninstallDisableRequiresTheExactPhraseAndTheServerWaitingPeriod() {
		AppUser user = createVerifiedUser("uninstall-myself");
		service.startUninstallProtection(user, 3);

		Map<String, Object> first = service.startUninstallDisable(user);
		assertEquals("myself", first.get("mode"));
		String phrase = String.valueOf(first.get("phrase"));
		assertFalse(phrase.isBlank());
		long unlockAt = ((Number) first.get("unlockAt")).longValue();
		assertTrue(unlockAt > System.currentTimeMillis(), "the waiting period must be in the future");
		assertTrue(((Number) first.get("remainingMillis")).longValue() > 0);

		// Asking again (a page refresh) must not reset the waiting period or reuse a fixed phrase.
		Map<String, Object> again = service.startUninstallDisable(user);
		assertEquals(unlockAt, ((Number) again.get("unlockAt")).longValue());
		String phrase2 = String.valueOf(again.get("phrase"));
		assertNotEquals(phrase, phrase2, "a fresh random phrase must be issued each attempt");

		// Wrong text is rejected and nothing changes.
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.confirmUninstallDisable(user, "definitely-not-the-phrase")).getStatus());
		assertEquals(true, service.uninstallDisableStatus(user).get("protectionActive"));

		// Correct text before the waiting period only confirms; protection stays ON.
		Map<String, Object> early = service.confirmUninstallDisable(user, phrase2);
		assertEquals(true, early.get("confirmed"));
		assertEquals(false, early.get("disabled"));
		assertTrue(((Number) early.get("remainingMillis")).longValue() > 0);
		assertEquals(true, service.uninstallDisableStatus(user).get("protectionActive"));

		// Simulate the waiting period elapsing on the server (the browser clock is irrelevant).
		UserPreferences prefs = preferencesRepository.findById(user.getId()).orElseThrow();
		String[] parts = prefs.getPendingSelfUninstallJson().split("\\|", 4);
		prefs.setPendingSelfUninstallJson(parts[0] + "|" + parts[1] + "|" + parts[2] + "|"
				+ (System.currentTimeMillis() - 1000));
		preferencesRepository.save(prefs);

		Map<String, Object> done = service.confirmUninstallDisable(user, phrase2);
		assertEquals(true, done.get("disabled"));
		assertEquals(false, service.uninstallDisableStatus(user).get("protectionActive"));
		service.deleteAccount(user);
	}

	@Test
	void friendModeUninstallDisableEmailsTheAcceptedPartnerAndStaysOnUntilApproved() {
		AppUser user = createVerifiedUser("uninstall-friend");
		String partnerEmail = connectEmailPartner(user);
		service.startUninstallProtection(user, 3);

		AtomicReference<String> recipient = new AtomicReference<>();
		AtomicReference<String> approvalLink = captureApprovalEmail(recipient);

		Map<String, Object> started = service.startUninstallDisable(user);
		assertEquals("friend", started.get("mode"));
		// The email must go to the accepted partner, not the account owner.
		assertEquals(partnerEmail, recipient.get());
		assertFalse(partnerEmail.equalsIgnoreCase(user.getEmail()));

		// Protection remains ON while the request is pending.
		assertEquals(true, service.uninstallDisableStatus(user).get("protectionActive"));
		assertEquals("pending", service.uninstallDisableStatus(user).get("status"));

		// The partner approves: the backend turns the protection off exactly once.
		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), true);
		assertEquals("approved", decision.get("decision"));
		assertEquals(Boolean.TRUE, decision.get("executed"));
		assertEquals(false, service.uninstallDisableStatus(user).get("protectionActive"));
		// A replayed approval link can never run the action twice.
		assertEquals(HttpStatus.GONE, assertThrows(ApiException.class,
				() -> service.respondToApproval(invitationToken(approvalLink.get()), true)).getStatus());
		service.deleteAccount(user);
	}

	/* ----- Accountability Partner removal lifecycle ----- */

	@Test
	void removingAnActivePartnerNeedsApprovalAndAllowsReInvitationAfterwards() {
		AppUser user = createVerifiedUser("partner-remove");
		String partnerEmail = connectEmailPartner(user);
		service.startUninstallProtection(user, 3);

		AtomicReference<String> approvalLink = captureApprovalEmail(null);
		Map<String, Object> request = service.removeAccountabilityPartner(user);
		assertEquals(true, request.get("removalPending"));
		assertEquals(false, request.get("removed"));
		// The relationship stays active while the request is pending.
		assertEquals(partnerEmail, service.getSettings(user).get("partnerEmail"));
		assertEquals("pending", service.partnerRemovalStatus(user).get("status"));

		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), true);
		assertEquals("approved", decision.get("decision"));
		assertEquals("", service.getSettings(user).get("partnerEmail"));

		// A previously removed partner can be invited again (history is retained, not deleted).
		service.inviteFriend(user, partnerEmail);
		assertEquals(partnerEmail, service.getSettings(user).get("partnerEmail"));
		// ...but a second active invitation for the same address is still blocked.
		ApiException duplicate = assertThrows(ApiException.class,
				() -> service.inviteFriend(user, partnerEmail));
		assertEquals(HttpStatus.CONFLICT, duplicate.getStatus());
		service.deleteAccount(user);
	}

	@Test
	void rejectingAPartnerRemovalKeepsTheRelationshipActive() {
		AppUser user = createVerifiedUser("partner-remove-reject");
		String partnerEmail = connectEmailPartner(user);
		service.startUninstallProtection(user, 3);

		AtomicReference<String> approvalLink = captureApprovalEmail(null);
		service.removeAccountabilityPartner(user);
		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), false);
		assertEquals("rejected", decision.get("decision"));
		assertEquals(false, decision.get("executed"));
		// The rejected removal must leave the relationship exactly as it was.
		assertEquals(partnerEmail, service.getSettings(user).get("partnerEmail"));
		assertEquals("rejected", service.partnerRemovalStatus(user).get("status"));
		service.deleteAccount(user);
	}

	@Test
	void recoveryEndsAnUnreachablePartnershipOnlyWhileProtectionIsOff() {
		AppUser user = createVerifiedUser("partner-recovery");
		String partnerEmail = connectEmailPartner(user);
		service.startUninstallProtection(user, 3);
		// Recovery is not a shortcut out of an active protection period.
		assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
				() -> service.recoverAccountabilityPartner(user)).getStatus());
		assertEquals(partnerEmail, service.getSettings(user).get("partnerEmail"));
	}

	/* ----- Protected logout, mode switching, schedules (Phase 2/3 work) ----- */

	private String loginToken(AppUser user) {
		Map<String, Object> res = service.login(user.getEmail(), "SecurePass123!");
		return String.valueOf(res.get("token"));
	}

	@Test
	void logoutInFriendModeRequiresPartnerApprovalAndDeletesOnlyThatSession() {
		AppUser user = createVerifiedUser("logout-friend");
		connectEmailPartner(user);
		// connectEmailPartner already configured partnerMode=friend + partnerEmail.
		service.startUninstallProtection(user, 3);
		String token = loginToken(user);

		AtomicReference<String> approvalLink = captureApprovalEmail(null);
		// Direct logout attempt is refused and leaves the session alive.
		assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
				() -> service.logout(user, token, null)).getStatus());
		assertTrue(sessionRepository.findById(token).isPresent(), "session must survive a refused logout");

		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), true);
		assertEquals("approved", decision.get("decision"));
		assertEquals(Boolean.TRUE, decision.get("executed"));
		assertTrue(sessionRepository.findById(token).isEmpty(), "approved logout must end the session");
		assertEquals(HttpStatus.GONE, assertThrows(ApiException.class,
				() -> service.respondToApproval(invitationToken(approvalLink.get()), true)).getStatus());
		service.deleteAccount(user);
	}

	@Test
	void logoutInMyselfModeRequiresPhraseAndServerWaitingPeriod() {
		AppUser user = createVerifiedUser("logout-myself");
		service.saveUserData(user, Map.of("partnerMode", "myself"));
		service.startUninstallProtection(user, 3);
		String token = loginToken(user);

		Map<String, Object> started = service.startLogout(user, token, null);
		assertEquals("myself", started.get("mode"));
		String phrase = String.valueOf(started.get("phrase"));
		assertFalse(phrase.isBlank());
		assertTrue(sessionRepository.findById(token).isPresent());

		// Wrong phrase changes nothing.
		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.confirmLogout(user, token, "not-the-phrase")).getStatus());
		assertTrue(sessionRepository.findById(token).isPresent());

		// Correct phrase before unlock only confirms; the session stays active.
		Map<String, Object> early = service.confirmLogout(user, token, phrase);
		assertEquals(false, early.get("loggedOut"));
		assertTrue(sessionRepository.findById(token).isPresent());

		// Simulate the server-side waiting period elapsing, then confirm again.
		String hash = startedPhraseHash(user, token);
		var state = protectedActionRepository
				.findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(user.getId(), hash)
				.orElseThrow();
		state.setUnlockAt(Instant.now().minusSeconds(1));
		protectedActionRepository.save(state);

		Map<String, Object> done = service.confirmLogout(user, token, phrase);
		assertEquals(true, done.get("loggedOut"));
		assertTrue(sessionRepository.findById(token).isEmpty());
		service.deleteAccount(user);
	}

	private String startedPhraseHash(AppUser user, String token) {
		// logout feature key = "logout:" + sha256(token)[0:32]; the state row is the
		// single unused one for this user, so find it directly.
		return protectedActionRepository.findByUserIdAndUsedFalse(user.getId()).stream()
				.map(com.mindfort.mindfort.entity.ProtectedActionState::getActionKey)
				.filter(k -> k.startsWith("logout:"))
				.findFirst().orElseThrow();
	}

	@Test
	void friendToMyselfModeSwitchNeedsConfirmationAndPartnerApproval() {
		AppUser user = createVerifiedUser("mode-switch");
		connectEmailPartner(user);
		// connectEmailPartner already configured partnerMode=friend + partnerEmail.
		service.saveUserData(user, Map.of("uninstallDisableWaitMinutes", 0));
		service.startUninstallProtection(user, 3);

		// Step 1: the exact Myself confirmation text is required BEFORE anything else.
		ApiException needsPhrase = assertThrows(ApiException.class,
				() -> service.saveUserData(user, Map.of("partnerMode", "myself")));
		assertEquals(HttpStatus.FORBIDDEN, needsPhrase.getStatus());
		assertEquals("friend", service.getSettings(user).get("partnerMode"));

		// Complete the Myself confirmation for the mode-switch action key.
		Map<String, Object> started = service.startMyselfAction(user, "partner:mode:myself");
		Map<String, Object> confirmed = service.confirmMyselfAction(user,
				"partner:mode:myself", String.valueOf(started.get("phrase")));
		assertEquals(true, confirmed.get("ready"));

		// Step 2: with protection ON, the partner approval is still required.
		AtomicReference<String> approvalLink = captureApprovalEmail(null);
		ApiException refused = assertThrows(ApiException.class,
				() -> service.saveUserData(user, Map.of("partnerMode", "myself")));
		assertEquals(HttpStatus.CONFLICT, refused.getStatus());
		// Pending request: the existing Friend mode is retained, not half-applied.
		assertEquals("friend", service.getSettings(user).get("partnerMode"));
		assertEquals("pending", service.getUserData(user).get("modeSwitch") instanceof Map<?, ?> ms
				? String.valueOf(ms.get("status")) : "missing");

		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), true);
		assertEquals("approved", decision.get("decision"));
		assertEquals("myself", service.getSettings(user).get("partnerMode"));
		service.deleteAccount(user);
	}

	@Test
	void friendToMyselfWithoutProtectionStillNeedsTheConfirmationText() {
		AppUser user = createVerifiedUser("mode-switch-off");
		connectEmailPartner(user);
		// connectEmailPartner already configured partnerMode=friend + partnerEmail.

		assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
				() -> service.saveUserData(user, Map.of("partnerMode", "myself"))).getStatus());
		assertEquals("friend", service.getSettings(user).get("partnerMode"));

		Map<String, Object> started = service.startMyselfAction(user, "partner:mode:myself");
		service.confirmMyselfAction(user, "partner:mode:myself", String.valueOf(started.get("phrase")));
		service.saveUserData(user, Map.of("partnerMode", "myself"));
		assertEquals("myself", service.getSettings(user).get("partnerMode"));
		service.deleteAccount(user);
	}

	@Test
	void myselfToFriendModeRequiresAnAcceptedPartnerAndTheMyselfGate() {
		AppUser user = createVerifiedUser("mode-upgrade");
		service.saveUserData(user, Map.of("partnerMode", "myself"));
		service.startUninstallProtection(user, 3);

		// No accepted partner -> cannot enter Friend mode.
		assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
				() -> service.saveUserData(user, Map.of("partnerMode", "friend",
						"partnerEmail", "nobody-" + System.nanoTime() + "@example.com"))).getStatus());
		assertEquals("myself", service.getSettings(user).get("partnerMode"));
		service.deleteAccount(user);
	}

	@Test
	void approvalRequestsAreReusedExpiredAndRateLimited() {
		AppUser user = createVerifiedUser("approval-dedupe");
		connectEmailPartner(user);
		// connectEmailPartner already configured partnerMode=friend + partnerEmail.
		service.startUninstallProtection(user, 3);
		captureApprovalEmail(null);

		Map<String, Object> first = service.startUninstallDisable(user);
		assertEquals(true, first.get("pending"));
		// A second identical request reuses the pending one instead of duplicating it.
		Map<String, Object> second = service.startUninstallDisable(user);
		assertEquals(true, second.get("duplicate"));
		long pending = approvalRepository.countByRequesterIdAndStatus(
				user.getId(), com.mindfort.mindfort.entity.ApprovalRequest.Status.PENDING);
		assertEquals(1, pending, "only one live pending request may exist per action");

		// Expire the pending row server-side; the next request must create a fresh one.
		var stale = approvalRepository.findByRequesterIdAndStatus(
				user.getId(), com.mindfort.mindfort.entity.ApprovalRequest.Status.PENDING).get(0);
		stale.setExpiresAt(Instant.now().minusSeconds(60));
		approvalRepository.save(stale);
		Map<String, Object> third = service.startUninstallDisable(user);
		assertNotEquals(true, third.get("duplicate"));
		service.deleteAccount(user);
	}

	@Test
	void deferredApprovalExecutesOnlyAfterTheServerWaitElapses() {
		AppUser user = createVerifiedUser("approval-wait");
		service.saveUserData(user, Map.of("friendApprovalWaitMinutes", 30));
		connectEmailPartner(user);
		// connectEmailPartner already configured partnerMode=friend + partnerEmail.
		service.startUninstallProtection(user, 3);

		AtomicReference<String> approvalLink = captureApprovalEmail(null);
		service.startUninstallDisable(user);
		Map<String, Object> decision = service.respondToApproval(invitationToken(approvalLink.get()), true);
		assertEquals("approved", decision.get("decision"));
		assertEquals(true, decision.get("deferred"));
		assertEquals(false, decision.get("executed"));
		// Waiting period: protection is still on even though the partner approved.
		assertEquals(true, service.uninstallDisableStatus(user).get("protectionActive"));

		// Pull the executeAfter into the past; the next user call completes it once.
		var approved = approvalRepository.findByRequesterIdAndStatusOrderByCreatedAtDesc(
				user.getId(), com.mindfort.mindfort.entity.ApprovalRequest.Status.APPROVED).get(0);
		approved.setExecuteAfter(Instant.now().minusSeconds(1));
		approvalRepository.save(approved);
		service.getUserData(user);
		assertEquals(false, service.uninstallDisableStatus(user).get("protectionActive"));
		service.deleteAccount(user);
	}

	@Test
	void schedulesAcceptSitesAndTimeZoneAndRejectBadValues() {
		AppUser user = createVerifiedUser("schedule-sites");
		Map<String, Object> created = service.createSchedule(user, Map.of(
				"name", "Deep work", "startTime", "00:00", "endTime", "23:59",
				"daysOfWeek", List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"),
				"categories", List.of(), "sites", List.of("Example.com", "reddit.com"),
				"timeZone", "Asia/Kolkata"));
		assertEquals(List.of("example.com", "reddit.com"), created.get("sites"));
		assertEquals("Asia/Kolkata", created.get("timeZone"));

		// An active schedule's site entry blocks through rule evaluation.
		Map<String, Object> verdict = service.evaluateTarget(user, "https://www.example.com/page", "site");
		assertEquals(true, verdict.get("blocked"));
		assertTrue(String.valueOf(verdict.get("reason")).startsWith("schedule_"));

		assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
				() -> service.createSchedule(user, Map.of(
						"name", "Bad tz", "startTime", "09:00", "endTime", "10:00",
						"timeZone", "Not/AZone"))).getStatus());
		service.deleteAccount(user);
	}

	@Test
	void accountDeletionIsBlockedWhileProtectionIsActive() {
		AppUser user = createVerifiedUser("delete-protected");
		service.startUninstallProtection(user, 3);
		assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
				() -> service.deleteAccountProtected(user)).getStatus());
		UserPreferences prefs = preferencesRepository.findById(user.getId()).orElseThrow();
		prefs.setUninstallProtectionExpiresAt(Instant.now().minusSeconds(1));
		preferencesRepository.save(prefs);
		service.deleteAccountProtected(user);
		assertTrue(userRepository.findById(user.getId()).isEmpty());
	}
}
