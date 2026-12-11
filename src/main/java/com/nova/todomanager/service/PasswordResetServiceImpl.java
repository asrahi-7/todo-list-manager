package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.PasswordResetToken;
import com.nova.todomanager.repository.PasswordResetTokenRepository;
import com.nova.todomanager.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Forgot-password rules:
 *  - Step 1 (start): username -> the account's security question.
 *  - Step 2 (verify): the 8-digit recovery code OR the security
 *    answer (either one) is checked against its BCrypt hash. Five
 *    wrong tries within 15 minutes lock further tries for that
 *    username (an admin can unlock them); every failure message
 *    tells the user to contact the admin (asrahi420@gmail.com).
 *    Admins never set or learn passwords - see ResetRequestService
 *    for the "lost both" case.
 *  - Step 3 (reset): a single-use token (10-minute expiry, stored
 *    as a SHA-256 hash) sets the new password and ends all of the
 *    user's existing sessions. Encrypted notes stay locked until
 *    the browser rewraps their key (recovery-code reset: at once;
 *    answer reset: after the code is entered).
 * Profile security changes always require the current password.
 */
@Service
public class PasswordResetServiceImpl implements PasswordResetService {

    static final String ADMIN_CONTACT = "asrahi420@gmail.com";
    static final String CONTACT_HINT =
            "If you cannot reset your password, contact the admin at " + ADMIN_CONTACT
                    + " for help (the admin cannot see or set your password - "
                    + "they can only unlock tries or approve a supervised reset).";
    static final int MAX_FAILED_ATTEMPTS = 5;
    static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(15);
    static final int TOKEN_MINUTES = 10;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivityService activityService;
    private final AuthService authService;
    private final ResetDelayGuard delayGuard;
    private final ResetRequestService resetRequestService;
    private final SecureRandom secureRandom = new SecureRandom();

    /** Failed verify times per username (rate limiting, in memory). */
    private final Map<String, Deque<Instant>> failedAttempts = new ConcurrentHashMap<>();

    public PasswordResetServiceImpl(UserRepository userRepository,
                                    PasswordResetTokenRepository tokenRepository,
                                    PasswordEncoder passwordEncoder,
                                    ActivityService activityService,
                                    AuthService authService,
                                    ResetDelayGuard delayGuard,
                                    @org.springframework.context.annotation.Lazy
                                    ResetRequestService resetRequestService) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.activityService = activityService;
        this.authService = authService;
        this.delayGuard = delayGuard;
        this.resetRequestService = resetRequestService;
    }

    @Override
    public Dtos.ForgotStartResponse startForgot(String username) {
        AppUser user = findUser(username);
        delayGuard.assertForgotAllowed(user);
        if (!user.hasSecurityQuestion()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This account has no security question set, so it cannot use "
                            + "self-service password reset. " + CONTACT_HINT);
        }
        return new Dtos.ForgotStartResponse(user.getUsername(), user.getSecurityQuestion());
    }

    @Override
    @Transactional
    public Dtos.ForgotVerifyResponse verifyForgot(Dtos.ForgotVerifyRequest request) {
        String key = rateKey(request.username());
        if (isLocked(key)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong tries. Password reset is locked for this account "
                            + "for a while. " + CONTACT_HINT);
        }
        AppUser user = userRepository.findByUsername(request.username().trim()).orElse(null);
        if (user != null) {
            delayGuard.assertForgotAllowed(user);
        }
        String proofType = user != null && user.hasSecurityQuestion()
                ? proofType(user, request) : null;
        if (proofType == null) {
            recordFailure(key);
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "That recovery code or answer is not correct. "
                            + "Check it and try again. " + CONTACT_HINT);
        }
        failedAttempts.remove(key);
        String token = SecurityUtil.generateResetToken(secureRandom);
        tokenRepository.save(new PasswordResetToken(user, SecurityUtil.sha256Hex(token),
                LocalDateTime.now().plusMinutes(TOKEN_MINUTES), proofType));
        return new Dtos.ForgotVerifyResponse(token, TOKEN_MINUTES, proofType);
    }

    @Override
    @Transactional
    public void resetPassword(Dtos.ForgotResetRequest request) {
        if (!request.newPassword().equals(request.confirmPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Passwords do not match");
        }
        PasswordResetToken token = tokenRepository
                .findByTokenHash(SecurityUtil.sha256Hex(request.resetToken().trim()))
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "This reset link is invalid or has expired. "
                                + "Start the forgot-password steps again. " + CONTACT_HINT));
        if (!token.isUsableAt(LocalDateTime.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This reset link has expired or was already used. "
                            + "Start the forgot-password steps again. " + CONTACT_HINT);
        }
        AppUser user = token.getUser();
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        // The password wrap of the notes key no longer matches: notes
        // stay locked until the browser rewraps (at once after a
        // recovery-code reset, later after an answer reset).
        if (user.hasNotesKeys()) {
            user.setNotesLocked(true);
        }
        userRepository.save(user);
        token.setUsed(true);
        tokenRepository.save(token);
        // Anyone logged in with the old password is logged out everywhere.
        authService.invalidateSessions(user.getId());
        // A pending lost-both request is moot now: identity was proved.
        resetRequestService.cancelActiveForUser(user,
                "the user reset the password with the security answer / recovery code");
        activityService.log(user, ActivityAction.PASSWORD_RESET_SELF,
                "Reset the account password using the "
                        + ("CODE".equals(token.getProofType()) ? "recovery code" : "security question"));
    }

    @Override
    public Dtos.SecurityInfoResponse securityInfo(AppUser user) {
        String contactName = user.getTrustedContactId() == null ? null
                : userRepository.findById(user.getTrustedContactId())
                .map(AppUser::getUsername).orElse(null);
        return new Dtos.SecurityInfoResponse(user.getSecurityQuestion(),
                user.getRecoveryCodeHash() != null, contactName,
                user.hasNotesKeys(), user.getWrappedDekRecovery() != null);
    }

    @Override
    @Transactional
    public Dtos.SecurityInfoResponse updateTrustedContact(AppUser user,
                                                           Dtos.TrustedContactRequest request) {
        requireCurrentPassword(user, request.currentPassword());
        Long contactId = resolveTrustedContactId(request.trustedContactUsername(), user.getId());
        user.setTrustedContactId(contactId);
        userRepository.save(user);
        activityService.log(user, ActivityAction.TRUSTED_CONTACT_CHANGED,
                contactId == null ? "Removed the trusted contact"
                        : "Set trusted contact to '" + request.trustedContactUsername().trim() + "'");
        return securityInfo(user);
    }

    @Override
    public Long resolveTrustedContactId(String username, Long selfId) {
        if (username == null || username.isBlank()) {
            return null;
        }
        AppUser contact = userRepository.findByUsername(username.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "No user found with username '" + username.trim()
                                + "' - the trusted contact must already have an account here."));
        if (selfId != null && contact.getId().equals(selfId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "You cannot be your own trusted contact - choose another person.");
        }
        if (contact.getStatus() != com.nova.todomanager.model.AccountStatus.ACTIVE) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "That account is not active yet, so it cannot be a trusted contact.");
        }
        return contact.getId();
    }

    @Override
    @Transactional
    public void unlockAttempts(AppUser admin, String username) {
        failedAttempts.remove(rateKey(username));
        userRepository.findByUsername(username == null ? "" : username.trim())
                .ifPresent(user -> activityService.log(user, ActivityAction.RESET_UNLOCKED,
                        "Admin '" + admin.getUsername()
                                + "' unlocked password-reset tries after too many wrong attempts"));
    }

    @Override
    @Transactional
    public void updateSecurity(AppUser user, Dtos.SecurityUpdateRequest request) {
        requireCurrentPassword(user, request.currentPassword());
        user.setSecurityQuestion(request.securityQuestion().trim());
        user.setSecurityAnswerHash(passwordEncoder.encode(
                SecurityUtil.normalizeAnswer(request.securityAnswer())));
        userRepository.save(user);
        activityService.log(user, ActivityAction.SECURITY_UPDATED,
                "Changed the security question / answer");
    }

    // There is deliberately NO regenerate-code operation: the
    // recovery code is the notes-encryption code, issued once.
    // It can never be reset - not by the user, not by an admin,
    // not by the system. Forgetting it (with the password) means
    // the encrypted notes are deleted by the lost-both reset.

    /* ---------- helpers ---------- */

    private AppUser findUser(String username) {
        return userRepository.findByUsername(username == null ? "" : username.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "No account found with that username. Check the spelling. "
                                + CONTACT_HINT));
    }

    /**
     * Either the recovery code OR the security answer proves
     * identity. Returns which proof matched ("CODE" / "ANSWER"),
     * or null when neither did.
     */
    private String proofType(AppUser user, Dtos.ForgotVerifyRequest request) {
        String code = request.code() == null ? "" : request.code().replaceAll("\\s+", "");
        if (!code.isEmpty() && user.getRecoveryCodeHash() != null
                && passwordEncoder.matches(code, user.getRecoveryCodeHash())) {
            return "CODE";
        }
        String answer = SecurityUtil.normalizeAnswer(request.answer());
        if (!answer.isEmpty() && user.getSecurityAnswerHash() != null
                && passwordEncoder.matches(answer, user.getSecurityAnswerHash())) {
            return "ANSWER";
        }
        return null;
    }

    private void requireCurrentPassword(AppUser user, String currentPassword) {
        if (currentPassword == null
                || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Current password is wrong");
        }
    }

    private String rateKey(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isLocked(String key) {
        Deque<Instant> attempts = failedAttempts.get(key);
        if (attempts == null) {
            return false;
        }
        prune(attempts);
        return attempts.size() >= MAX_FAILED_ATTEMPTS;
    }

    private void recordFailure(String key) {
        Deque<Instant> attempts = failedAttempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (attempts) {
            prune(attempts);
            attempts.addLast(Instant.now());
        }
    }

    private void prune(Deque<Instant> attempts) {
        Instant cutoff = Instant.now().minus(ATTEMPT_WINDOW);
        while (!attempts.isEmpty() && attempts.peekFirst().isBefore(cutoff)) {
            attempts.pollFirst();
        }
    }
}
