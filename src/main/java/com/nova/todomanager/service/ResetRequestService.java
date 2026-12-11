package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

import java.util.List;

/**
 * The "lost both" password reset: the user lost the security
 * answer AND the 8-digit recovery code.
 *
 * Nobody ever sets the user's password for them. A reset needs two
 * approvals from two different people (one admin + the user's own
 * trusted contact), then a 24-hour delay during which the old
 * password keeps working and the user can cancel from a banner,
 * then a one-time completion code the user spends to set a new
 * password themselves. Every step is audit-logged. Completing
 * the reset deletes the old encrypted notes (the encryption code
 * is lost and can never be reset) and issues a fresh notes key
 * and a fresh code.
 */
public interface ResetRequestService {

    /** Public: start a lost-both reset for a username. */
    Dtos.ResetRequestStatusResponse createRequest(String username);

    /** Public: follow a lost-both reset without logging in. */
    Dtos.ResetRequestStatusResponse status(String username);

    /** Public: the user cancels by proving the answer/code after all. */
    Dtos.ResetRequestStatusResponse cancelByProof(Dtos.ResetCancelRequest request);

    /**
     * The logged-in user cancels from the delay banner (old password
     * login). Cancelling restores the normal state completely.
     */
    Dtos.ResetRequestStatusResponse cancelByAuthenticated(AppUser user);

    /** Public: spend the completion code and set new credentials. */
    Dtos.ResetCompleteResponse complete(Dtos.ResetCompleteRequest request);

    /** Admin queue: all reset requests, newest first. */
    List<Dtos.ResetRequestResponse> adminQueue();

    /** Requests waiting for this user's trusted-contact approval. */
    List<Dtos.ResetRequestResponse> contactInbox(AppUser contact);

    /** Admin approval (never the requesting user). */
    Dtos.ResetRequestResponse adminApprove(AppUser admin, Long requestId, boolean inPersonVerified);

    /** Trusted-contact approval (only the chosen contact). */
    Dtos.ResetRequestResponse contactApprove(AppUser contact, Long requestId, boolean inPersonVerified);

    /** Admin cancels a request at any unfinished stage. */
    Dtos.ResetRequestResponse adminCancel(AppUser admin, Long requestId);

    /**
     * Reveal the one-time completion code (READY requests only).
     * The plain code is returned once per reveal; revealing again
     * generates a fresh code and kills the previous one.
     */
    Dtos.ResetCodeRevealResponse revealCode(AppUser actor, Long requestId);

    /** Auto-cancel an in-progress request (normal reset succeeded). */
    void cancelActiveForUser(AppUser user, String reason);
}
