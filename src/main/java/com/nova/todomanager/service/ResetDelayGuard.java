package com.nova.todomanager.service;

import com.nova.todomanager.exception.ForbiddenException;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.ResetRequest;
import com.nova.todomanager.model.ResetRequestStatus;
import com.nova.todomanager.repository.ResetRequestRepository;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * Guards the lost-both reset delay window.
 *
 * During the 24-hour delay the account is NOT frozen: the old
 * password keeps working, and the logged-in user sees a banner
 * with a Cancel button. That is the collusion defence - even if
 * an admin and a trusted contact acted together, the real user
 * keeps full access during the window and can stop the reset.
 *
 * Only when the delay has ended (READY) does the old password
 * stop working: login is then rejected until the user completes
 * the reset with the one-time code (or cancels it by proving the
 * security answer / recovery code).
 */
@Component
public class ResetDelayGuard {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ResetRequestRepository resetRequestRepository;

    public ResetDelayGuard(ResetRequestRepository resetRequestRepository) {
        this.resetRequestRepository = resetRequestRepository;
    }

    /** The user's latest reset request, if it is still active. */
    public Optional<ResetRequest> activeRequest(AppUser user) {
        if (user == null || user.getId() == null) {
            return Optional.empty();
        }
        return resetRequestRepository.findFirstByUserIdOrderByIdDesc(user.getId())
                .filter(r -> r.isActiveAt(LocalDateTime.now()));
    }

    /** When the running delay ends (for the banner), or null. */
    public LocalDateTime delayEndsAt(AppUser user) {
        return activeRequest(user)
                .filter(r -> r.effectiveStatus(LocalDateTime.now())
                        == ResetRequestStatus.DELAY)
                .map(ResetRequest::getDelayEndsAt)
                .orElse(null);
    }

    /** True once the delay is over and only the completion code works. */
    public boolean isReady(AppUser user) {
        return activeRequest(user)
                .map(r -> r.effectiveStatus(LocalDateTime.now())
                        == ResetRequestStatus.READY)
                .orElse(false);
    }

    /**
     * Login/session gate: allowed during the delay (the banner
     * offers Cancel), blocked once READY - the old password no
     * longer works and the reset must be completed or cancelled
     * with the security answer / recovery code.
     */
    public void assertLoginAllowed(AppUser user) {
        if (isReady(user)) {
            throw new ForbiddenException(
                    "Your password reset is ready to complete: the old password "
                            + "no longer works. Finish the reset with the one-time "
                            + "completion code from the admin (Forgot password -> "
                            + "\"I lost both\"), or cancel it there with your security "
                            + "answer / recovery code. Help: "
                            + PasswordResetServiceImpl.ADMIN_CONTACT + ".");
        }
    }

    /** Forgot-flow gate: blocked only once READY (code or cancel-by-proof instead). */
    public void assertForgotAllowed(AppUser user) {
        assertLoginAllowed(user);
    }

    /** Human-readable delay end for messages. */
    public String formatWhen(LocalDateTime when) {
        return when == null ? "soon" : when.format(WHEN);
    }
}
