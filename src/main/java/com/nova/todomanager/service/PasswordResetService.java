package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

/**
 * Forgot-password system without email: the user proves who they
 * are with their 8-digit recovery code OR the answer to their
 * security question, then sets a new password with a short-lived
 * single-use token. Also covers the Profile security settings
 * (change question/answer, choose a trusted contact).
 *
 * The recovery code doubles as the notes-encryption code: it is
 * issued once and can NEVER be reset or regenerated - there is
 * deliberately no regenerate operation here.
 *
 * Admins never set or learn a user's password: their only
 * reset-related power here is unlocking the try-limit after too
 * many wrong attempts. The "lost both" case lives in
 * {@link ResetRequestService}.
 */
public interface PasswordResetService {

    /** Step 1: find the account and return its security question. */
    Dtos.ForgotStartResponse startForgot(String username);

    /** Step 2: check the recovery code or the answer; issue a reset token. */
    Dtos.ForgotVerifyResponse verifyForgot(Dtos.ForgotVerifyRequest request);

    /** Step 3: spend the reset token and set the new password. */
    void resetPassword(Dtos.ForgotResetRequest request);

    /** Current security settings for the Profile page (no secrets). */
    Dtos.SecurityInfoResponse securityInfo(AppUser user);

    /** Change security question + answer (current password required). */
    void updateSecurity(AppUser user, Dtos.SecurityUpdateRequest request);

    /** Choose/change the trusted contact (current password required). */
    Dtos.SecurityInfoResponse updateTrustedContact(AppUser user,
                                                    Dtos.TrustedContactRequest request);

    /** Admin action: clear the wrong-try lockout for one username. */
    void unlockAttempts(AppUser admin, String username);

    /** Resolves a trusted-contact username to a user id (validation shared with registration). */
    Long resolveTrustedContactId(String username, Long selfId);
}
