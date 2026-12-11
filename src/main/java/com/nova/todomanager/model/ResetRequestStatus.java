package com.nova.todomanager.model;

/**
 * Life-cycle of a "lost both" password reset request (the user lost
 * the security answer AND the 8-digit recovery code):
 *
 * PENDING_APPROVALS -> approvals are being collected (one admin +
 *                      the user's trusted contact).
 * DELAY             -> approvals complete; the 24-hour safety delay
 *                      is running. The old password still works and
 *                      the user can cancel from the banner.
 * READY             -> delay over; the one-time completion code can
 *                      be revealed by an admin and used by the user.
 * COMPLETED         -> the user set a new password with the code.
 * CANCELLED         -> cancelled by an admin, or by the user proving
 *                      the answer/code after all.
 * EXPIRED           -> not completed within the allowed window.
 *
 * READY and EXPIRED are computed from the stored timestamps, so a
 * request never needs a background job to move forward.
 */
public enum ResetRequestStatus {
    PENDING_APPROVALS,
    DELAY,
    READY,
    COMPLETED,
    CANCELLED,
    EXPIRED
}
