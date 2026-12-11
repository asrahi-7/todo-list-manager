package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.ForbiddenException;
import com.nova.todomanager.exception.NotFoundException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.ResetRequest;
import com.nova.todomanager.model.ResetRequestStatus;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.ResetRequestRepository;
import com.nova.todomanager.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lost-both reset rules. The delay between approvals and code use
 * is the collusion defence: during the whole delay the old
 * password keeps working and the real user sees a banner with a
 * Cancel button, so even colluding approvers cannot act silently.
 * Completing the reset deletes the old encrypted notes: the
 * encryption code that could open them is lost and can never be
 * reset, so they could never be read again. A fresh notes key and
 * a fresh code start over (the user is warned before completing).
 */
@Service
public class ResetRequestServiceImpl implements ResetRequestService {

    static final int MAX_REQUESTS_PER_DAY = 3;
    static final int MAX_CODE_ATTEMPTS = 5;
    static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(15);

    private final UserRepository userRepository;
    private final ResetRequestRepository resetRequestRepository;
    private final NoteRepository noteRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivityService activityService;
    private final AuthService authService;
    private final ResetDelayGuard delayGuard;
    private final SecureRandom secureRandom = new SecureRandom();
    private final long delayHours;

    /** Failed completion-code tries per username (rate limiting). */
    private final Map<String, Deque<Instant>> failedCodeAttempts = new ConcurrentHashMap<>();

    public ResetRequestServiceImpl(UserRepository userRepository,
                                   ResetRequestRepository resetRequestRepository,
                                   NoteRepository noteRepository,
                                   PasswordEncoder passwordEncoder,
                                   ActivityService activityService,
                                   AuthService authService,
                                   ResetDelayGuard delayGuard,
                                   @Value("${app.reset.delay-hours:24}") long delayHours) {
        this.userRepository = userRepository;
        this.resetRequestRepository = resetRequestRepository;
        this.noteRepository = noteRepository;
        this.passwordEncoder = passwordEncoder;
        this.activityService = activityService;
        this.authService = authService;
        this.delayGuard = delayGuard;
        this.delayHours = delayHours;
    }

    /* ---------------- public flow ---------------- */

    @Override
    @Transactional
    public Dtos.ResetRequestStatusResponse createRequest(String username) {
        AppUser user = findUser(username);
        if (user.getStatus() != AccountStatus.ACTIVE) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This account is not active, so it cannot use password reset. "
                            + PasswordResetServiceImpl.CONTACT_HINT);
        }
        var existing = delayGuard.activeRequest(user);
        if (existing.isPresent()) {
            return toStatus(existing.get(), "A password reset is already in progress "
                    + "for this account. Follow its status here.");
        }
        long recent = resetRequestRepository.countByUserIdAndCreatedAtAfter(
                user.getId(), LocalDateTime.now().minusDays(1));
        if (recent >= MAX_REQUESTS_PER_DAY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many reset requests for this account today. "
                            + PasswordResetServiceImpl.CONTACT_HINT);
        }
        ResetRequest request = resetRequestRepository.save(new ResetRequest(user));
        activityService.log(user, ActivityAction.RESET_REQUESTED,
                "Asked for a lost-both password reset (security answer and recovery code lost)");
        return toStatus(request, "Reset requested. An admin and your trusted contact "
                + "must both approve before the safety delay starts.");
    }

    @Override
    public Dtos.ResetRequestStatusResponse status(String username) {
        AppUser user = findUser(username);
        return delayGuard.activeRequest(user)
                .map(r -> toStatus(r, statusMessage(r)))
                .orElseGet(() -> new Dtos.ResetRequestStatusResponse(
                        user.getUsername(), "NONE", false, false, false,
                        trustedContactName(user), null, null,
                        encryptedNotesCount(user),
                        "No password reset is in progress for this account."));
    }

    @Override
    @Transactional
    public Dtos.ResetRequestStatusResponse cancelByProof(Dtos.ResetCancelRequest request) {
        AppUser user = findUser(request.username());
        ResetRequest active = delayGuard.activeRequest(user)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "No password reset is in progress for this account."));
        if (!proofMatches(user, request.code(), request.answer())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "That recovery code or answer is not correct, so the reset "
                            + "cannot be cancelled this way. "
                            + PasswordResetServiceImpl.CONTACT_HINT);
        }
        cancel(active, "USER_PROOF",
                "Cancelled the lost-both reset by proving the security answer / recovery code");
        return toStatus(active, "Reset cancelled. Your old password works normally again.");
    }

    @Override
    @Transactional
    public Dtos.ResetRequestStatusResponse cancelByAuthenticated(AppUser user) {
        ResetRequest active = delayGuard.activeRequest(user)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "No password reset is in progress for this account."));
        cancel(active, "USER_LOGIN",
                "Cancelled the lost-both reset from the account banner (old password login)");
        return toStatus(active, "Reset cancelled. Your old password keeps working as before.");
    }

    @Override
    @Transactional
    public Dtos.ResetCompleteResponse complete(Dtos.ResetCompleteRequest request) {
        if (!request.newPassword().equals(request.confirmPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Passwords do not match");
        }
        AppUser user = findUser(request.username());
        String key = rateKey(request.username());
        if (isCodeLocked(key)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong completion codes. Wait a while and try again. "
                            + PasswordResetServiceImpl.CONTACT_HINT);
        }
        ResetRequest active = delayGuard.activeRequest(user)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "No password reset is in progress for this account."));
        LocalDateTime now = LocalDateTime.now();
        if (active.effectiveStatus(now) != ResetRequestStatus.READY) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This reset is not ready yet: " + statusMessage(active));
        }
        String code = request.code() == null ? "" : request.code().replaceAll("\\s+", "");
        boolean codeOk = !active.isCodeUsed()
                && active.getCompletionCodeHash() != null
                && active.getCodeExpiresAt() != null
                && now.isBefore(active.getCodeExpiresAt())
                && passwordEncoder.matches(code, active.getCompletionCodeHash());
        if (!codeOk) {
            recordCodeFailure(key);
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "That completion code is wrong or has expired. Ask the admin "
                            + "to reveal a fresh code. "
                            + PasswordResetServiceImpl.CONTACT_HINT);
        }
        failedCodeAttempts.remove(key);

        // New credentials, chosen by the user themselves.
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setSecurityQuestion(request.securityQuestion().trim());
        user.setSecurityAnswerHash(passwordEncoder.encode(
                SecurityUtil.normalizeAnswer(request.securityAnswer())));
        String newRecoveryCode = SecurityUtil.generateRecoveryCode(secureRandom);
        user.setRecoveryCodeHash(passwordEncoder.encode(newRecoveryCode));

        // The encryption code is lost and can never be reset, so
        // the old encrypted notes could never be opened again:
        // they are deleted (the user was warned before completing)
        // and a fresh notes key + fresh code start over. Any
        // not-yet-migrated plaintext notes survive and will be
        // encrypted with the fresh key at the next login.
        long deletedNotes = noteRepository.countByOwnerIdAndEncryptedTrue(user.getId());
        if (deletedNotes > 0) {
            noteRepository.deleteByOwnerIdAndEncryptedTrue(user.getId());
        }
        user.setCurrentKeyVersion(user.getCurrentKeyVersion() + 1);
        user.setNotesKeySalt(null);
        user.setWrappedDekPassword(null);
        user.setWrappedDekRecovery(null);
        user.setNotesLocked(false);
        // One-time token so the browser can upload the fresh
        // wrapped keys immediately (same flow as registration).
        String keySetupToken = java.util.UUID.randomUUID().toString();
        user.setKeySetupTokenHash(SecurityUtil.sha256Hex(keySetupToken));
        user.setResetNoticeAt(now);
        userRepository.save(user);

        active.setCodeUsed(true);
        active.setStatus(ResetRequestStatus.COMPLETED);
        active.setCompletedAt(now);
        resetRequestRepository.save(active);

        authService.invalidateSessions(user.getId());
        activityService.log(user, ActivityAction.RESET_COMPLETED_LOST_BOTH,
                "Completed the lost-both reset (admin + trusted-contact approval, "
                        + "safety delay passed). " + deletedNotes
                        + " old encrypted note(s) were deleted because the encryption "
                        + "code is lost and can never be reset; a fresh notes key and "
                        + "a fresh code were issued.");
        return new Dtos.ResetCompleteResponse(
                "Password reset complete. Log in with your new password. "
                        + deletedNotes + " old encrypted note(s) were deleted because "
                        + "the encryption code is lost - that cannot be undone. "
                        + "Save the new recovery code below: it can never be reset.",
                newRecoveryCode, deletedNotes, keySetupToken);
    }

    /* ---------------- approvals ---------------- */

    @Override
    public List<Dtos.ResetRequestResponse> adminQueue() {
        return resetRequestRepository.findAllByOrderByIdDesc().stream()
                .map(this::toResponse).toList();
    }

    @Override
    public List<Dtos.ResetRequestResponse> contactInbox(AppUser contact) {
        // Everything this contact is involved in and still active:
        // approvals waiting for them, delays running, and READY
        // requests whose completion code they may hand over.
        return resetRequestRepository.findAllByOrderByIdDesc().stream()
                .filter(r -> r.isActiveAt(LocalDateTime.now()))
                .filter(r -> Objects.equals(r.getUser().getTrustedContactId(), contact.getId()))
                .map(this::toResponse).toList();
    }

    @Override
    @Transactional
    public Dtos.ResetRequestResponse adminApprove(AppUser admin, Long requestId,
                                                  boolean inPersonVerified) {
        ResetRequest request = findRequest(requestId);
        requirePending(request);
        AppUser user = request.getUser();
        if (Objects.equals(admin.getId(), user.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "You cannot approve your own reset request - another admin must do it.");
        }
        if (request.getAdminApprovedById() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "An admin has already approved this request.");
        }
        if (Objects.equals(request.getContactApprovedById(), admin.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The two approvals must come from two different people - "
                            + "you already approved as the trusted contact.");
        }
        if (user.getTrustedContactId() == null && !inPersonVerified) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This user has no trusted contact, so you must verify their "
                            + "identity in person and tick the in-person box to approve.");
        }
        request.setAdminApprovedById(admin.getId());
        request.setAdminApprovedAt(LocalDateTime.now());
        if (inPersonVerified) {
            request.setInPersonVerified(true);
        }
        resetRequestRepository.save(request);
        activityService.log(user, ActivityAction.RESET_ADMIN_APPROVED,
                "Admin '" + admin.getUsername() + "' approved the lost-both reset"
                        + (inPersonVerified ? " (identity verified in person)" : ""));
        maybeStartDelay(request);
        return toResponse(request);
    }

    @Override
    @Transactional
    public Dtos.ResetRequestResponse contactApprove(AppUser contact, Long requestId,
                                                    boolean inPersonVerified) {
        ResetRequest request = findRequest(requestId);
        requirePending(request);
        AppUser user = request.getUser();
        if (!Objects.equals(user.getTrustedContactId(), contact.getId())) {
            throw new ForbiddenException(
                    "Only this user's chosen trusted contact can give this approval.");
        }
        if (request.getContactApprovedById() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The trusted contact has already approved this request.");
        }
        if (Objects.equals(request.getAdminApprovedById(), contact.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The two approvals must come from two different people - "
                            + "you already approved as the admin.");
        }
        if (isSoleAdmin(user) && !inPersonVerified) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This user is the only admin, so there is no second admin to "
                            + "approve. Tick the in-person box to confirm you verified "
                            + "their identity face to face.");
        }
        request.setContactApprovedById(contact.getId());
        request.setContactApprovedAt(LocalDateTime.now());
        if (inPersonVerified) {
            request.setInPersonVerified(true);
        }
        resetRequestRepository.save(request);
        activityService.log(user, ActivityAction.RESET_CONTACT_APPROVED,
                "Trusted contact '" + contact.getUsername()
                        + "' approved the lost-both reset"
                        + (inPersonVerified ? " (identity verified in person)" : ""));
        maybeStartDelay(request);
        return toResponse(request);
    }

    @Override
    @Transactional
    public Dtos.ResetRequestResponse adminCancel(AppUser admin, Long requestId) {
        ResetRequest request = findRequest(requestId);
        ResetRequestStatus s = request.effectiveStatus(LocalDateTime.now());
        if (s == ResetRequestStatus.COMPLETED || s == ResetRequestStatus.CANCELLED) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This reset request is already " + s + " and cannot be cancelled.");
        }
        cancel(request, "ADMIN",
                "Admin '" + admin.getUsername() + "' cancelled the lost-both reset");
        return toResponse(request);
    }

    @Override
    @Transactional
    public Dtos.ResetCodeRevealResponse revealCode(AppUser actor, Long requestId) {
        ResetRequest request = findRequest(requestId);
        AppUser user = request.getUser();
        if (Objects.equals(actor.getId(), user.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "You cannot reveal your own completion code - "
                            + "the admin or your trusted contact must hand it to you.");
        }
        boolean isContact = Objects.equals(user.getTrustedContactId(), actor.getId());
        if (!actor.isAdmin() && !isContact) {
            throw new ForbiddenException(
                    "Only an admin or the trusted contact can reveal the completion code.");
        }
        if (request.effectiveStatus(LocalDateTime.now()) != ResetRequestStatus.READY) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The completion code is not available yet: " + statusMessage(request));
        }
        String code = SecurityUtil.generateRecoveryCode(secureRandom);
        request.setCompletionCodeHash(passwordEncoder.encode(code));
        request.setCodeExpiresAt(LocalDateTime.now().plusHours(24));
        request.setCodeUsed(false);
        resetRequestRepository.save(request);
        activityService.log(user, ActivityAction.RESET_CODE_REVEALED,
                "Completion code revealed to '" + actor.getUsername()
                        + "' to hand to the user in person (valid 24 hours, single use)");
        return new Dtos.ResetCodeRevealResponse(code, request.getCodeExpiresAt());
    }

    @Override
    @Transactional
    public void cancelActiveForUser(AppUser user, String reason) {
        delayGuard.activeRequest(user).ifPresent(r ->
                cancel(r, "SYSTEM", "Lost-both reset cancelled automatically: " + reason));
    }

    /* ---------------- helpers ---------------- */

    private void cancel(ResetRequest request, String cancelledBy, String logDetails) {
        request.setStatus(ResetRequestStatus.CANCELLED);
        request.setCancelledBy(cancelledBy);
        resetRequestRepository.save(request);
        activityService.log(request.getUser(), ActivityAction.RESET_CANCELLED, logDetails);
    }

    /**
     * Starts the safety delay once both approvals are in. Sessions
     * are NOT invalidated: the old password keeps working during
     * the delay so the real user can see the banner and cancel.
     */
    private void maybeStartDelay(ResetRequest request) {
        if (!approvalsComplete(request)) {
            return;
        }
        request.setStatus(ResetRequestStatus.DELAY);
        request.setDelayEndsAt(LocalDateTime.now().plusHours(delayHours));
        resetRequestRepository.save(request);
        activityService.log(request.getUser(), ActivityAction.RESET_DELAY_STARTED,
                "Both approvals received. The " + delayHours + "-hour safety delay "
                        + "runs until " + request.getDelayEndsAt()
                        + ". The old password still works; logging in shows a banner "
                        + "with a Cancel button.");
    }

    private boolean approvalsComplete(ResetRequest request) {
        AppUser user = request.getUser();
        boolean adminOk = request.getAdminApprovedById() != null || isSoleAdmin(user);
        boolean contactOk = request.getContactApprovedById() != null
                || (user.getTrustedContactId() == null
                && request.isInPersonVerified()
                && request.getAdminApprovedById() != null);
        return adminOk && contactOk;
    }

    /** The requester is an admin and the only admin in the system. */
    private boolean isSoleAdmin(AppUser user) {
        return user.isAdmin() && userRepository.countByRole(Role.ADMIN) <= 1;
    }

    private void requirePending(ResetRequest request) {
        if (request.effectiveStatus(LocalDateTime.now())
                != ResetRequestStatus.PENDING_APPROVALS) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This reset request is no longer waiting for approvals ("
                            + request.effectiveStatus(LocalDateTime.now()) + ").");
        }
    }

    private ResetRequest findRequest(Long requestId) {
        return resetRequestRepository.findById(requestId)
                .orElseThrow(() -> new NotFoundException("Reset request not found"));
    }

    private AppUser findUser(String username) {
        return userRepository.findByUsername(username == null ? "" : username.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "No account found with that username. Check the spelling. "
                                + PasswordResetServiceImpl.CONTACT_HINT));
    }

    /** Either the recovery code OR the security answer proves identity. */
    private boolean proofMatches(AppUser user, String code, String answer) {
        String cleanCode = code == null ? "" : code.replaceAll("\\s+", "");
        if (!cleanCode.isEmpty() && user.getRecoveryCodeHash() != null
                && passwordEncoder.matches(cleanCode, user.getRecoveryCodeHash())) {
            return true;
        }
        String cleanAnswer = SecurityUtil.normalizeAnswer(answer);
        return !cleanAnswer.isEmpty() && user.getSecurityAnswerHash() != null
                && passwordEncoder.matches(cleanAnswer, user.getSecurityAnswerHash());
    }

/** Encrypted notes that completing this reset would delete. */
    private long encryptedNotesCount(AppUser user) {
        return noteRepository.countByOwnerIdAndEncryptedTrue(user.getId());
    }

    private String trustedContactName(AppUser user) {
        if (user.getTrustedContactId() == null) {
            return null;
        }
        return userRepository.findById(user.getTrustedContactId())
                .map(AppUser::getUsername).orElse(null);
    }

    private String usernameOf(Long userId) {
        if (userId == null) {
            return null;
        }
        return userRepository.findById(userId).map(AppUser::getUsername).orElse(null);
    }

    private String statusMessage(ResetRequest r) {
        return switch (r.effectiveStatus(LocalDateTime.now())) {
            case PENDING_APPROVALS -> "Waiting for approvals: "
                    + (r.getAdminApprovedById() == null ? "admin approval needed. " : "admin approved. ")
                    + (r.getUser().getTrustedContactId() == null
                    ? "This account has no trusted contact, so the admin must verify "
                    + "identity in person."
                    : r.getContactApprovedById() == null
                    ? "Trusted-contact approval needed."
                    : "Trusted contact approved.");
            case DELAY -> "Approvals complete. The safety delay ends at "
                    + r.getDelayEndsAt() + ". Until then the old password still "
                    + "works: log in to see the banner and cancel the reset if "
                    + "this was not you. You can also cancel here with your "
                    + "security answer or recovery code.";
            case READY -> "The safety delay is over and the old password no longer "
                    + "works. Ask the admin (or your trusted contact) for the "
                    + "one-time completion code, then finish the reset here. "
                    + "WARNING: your old encrypted notes will be deleted because "
                    + "the encryption code is lost. This cannot be undone.";
            case COMPLETED -> "This reset was completed. Log in with the new password.";
            case CANCELLED -> "This reset was cancelled. The old password works normally.";
            case EXPIRED -> "This reset expired. Start a new request if you still need one.";
        };
    }

    private Dtos.ResetRequestStatusResponse toStatus(ResetRequest r, String message) {
        AppUser user = r.getUser();
        return new Dtos.ResetRequestStatusResponse(
                user.getUsername(),
                r.effectiveStatus(LocalDateTime.now()).name(),
                r.getAdminApprovedById() != null,
                r.getContactApprovedById() != null,
                r.isInPersonVerified(),
                trustedContactName(user),
                r.getDelayEndsAt(),
                r.getCodeExpiresAt(),
                encryptedNotesCount(user),
                message);
    }

    private Dtos.ResetRequestResponse toResponse(ResetRequest r) {
        AppUser user = r.getUser();
        return new Dtos.ResetRequestResponse(
                r.getId(), user.getUsername(), user.getFullName(),
                r.effectiveStatus(LocalDateTime.now()).name(),
                usernameOf(r.getAdminApprovedById()), r.getAdminApprovedAt(),
                usernameOf(r.getContactApprovedById()), r.getContactApprovedAt(),
                trustedContactName(user), r.isInPersonVerified(),
                r.getDelayEndsAt(), r.getCodeExpiresAt(),
                r.getCreatedAt(), r.getCompletedAt(), r.getCancelledBy());
    }

    private String rateKey(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isCodeLocked(String key) {
        Deque<Instant> attempts = failedCodeAttempts.get(key);
        if (attempts == null) {
            return false;
        }
        prune(attempts);
        return attempts.size() >= MAX_CODE_ATTEMPTS;
    }

    private void recordCodeFailure(String key) {
        Deque<Instant> attempts = failedCodeAttempts.computeIfAbsent(key, k -> new ArrayDeque<>());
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
