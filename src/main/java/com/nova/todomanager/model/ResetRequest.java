package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * A "lost both" password reset request: the user lost the security
 * answer AND the recovery code, so self-service reset is impossible.
 *
 * Safety design (an admin must never be able to impersonate a user):
 *  - Nobody sets the user's password. The user sets it themselves
 *    at the end, with a one-time completion code.
 *  - Two different people must approve: one admin AND the user's
 *    own trusted contact (who approves from their own account).
 *    With no trusted contact, an admin must tick "identity verified
 *    in person" and the request is flagged IN_PERSON in the audit.
 *  - After approvals there is a 24-hour delay during which the
 *    OLD password keeps working and the logged-in user sees a
 *    banner with a Cancel button - so even colluding approvers
 *    cannot act silently: the real user has a full day to cancel.
 *  - Every step is written to the activity log, and the user's next
 *    login shows a banner about the reset.
 *  - Completing the reset deletes the old encrypted notes: the
 *    encryption code that could open them is lost and can never
 *    be reset, so they could never be read again. The user is
 *    warned about this before completing, and a fresh notes key
 *    plus a fresh code start over.
 */
@Entity
@Table(name = "reset_requests")
public class ResetRequest extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private AppUser user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ResetRequestStatus status = ResetRequestStatus.PENDING_APPROVALS;

    /** The admin who approved (never the requesting user). */
    private Long adminApprovedById;
    private LocalDateTime adminApprovedAt;

    /** The trusted contact who approved (from their own account). */
    private Long contactApprovedById;
    private LocalDateTime contactApprovedAt;

    /**
     * True when identity was verified face-to-face. Required when the
     * user has no trusted contact; also the fallback when the
     * requester is the only admin (contact approval + in-person).
     */
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean inPersonVerified;

    /** When the safety delay ends and the code becomes usable. */
    private LocalDateTime delayEndsAt;

    /** BCrypt hash of the one-time completion code (never plain). */
    @Column(length = 100)
    private String completionCodeHash;

    /** The completion code works only until this time (24h window). */
    private LocalDateTime codeExpiresAt;

    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean codeUsed;

    /** Who cancelled: "ADMIN", "USER_PROOF" or "SYSTEM". */
    @Column(length = 30)
    private String cancelledBy;

    private LocalDateTime completedAt;

    public ResetRequest() {
    }

    public ResetRequest(AppUser user) {
        this.user = user;
    }

    /**
     * The status right now: DELAY becomes READY once the delay has
     * passed, and an unfinished READY request EXPIRES 7 days after
     * the delay ended.
     */
    public ResetRequestStatus effectiveStatus(LocalDateTime now) {
        if (status == ResetRequestStatus.DELAY && delayEndsAt != null) {
            if (now.isAfter(delayEndsAt.plusDays(7))) {
                return ResetRequestStatus.EXPIRED;
            }
            if (!now.isBefore(delayEndsAt)) {
                return ResetRequestStatus.READY;
            }
        }
        return status;
    }

    /** Active = still in progress (approvals, delay, or ready to complete). */
    public boolean isActiveAt(LocalDateTime now) {
        ResetRequestStatus s = effectiveStatus(now);
        return s == ResetRequestStatus.PENDING_APPROVALS
                || s == ResetRequestStatus.DELAY
                || s == ResetRequestStatus.READY;
    }

    public AppUser getUser() {
        return user;
    }

    public ResetRequestStatus getStatus() {
        return status;
    }

    public void setStatus(ResetRequestStatus status) {
        this.status = status;
    }

    public Long getAdminApprovedById() {
        return adminApprovedById;
    }

    public void setAdminApprovedById(Long adminApprovedById) {
        this.adminApprovedById = adminApprovedById;
    }

    public LocalDateTime getAdminApprovedAt() {
        return adminApprovedAt;
    }

    public void setAdminApprovedAt(LocalDateTime adminApprovedAt) {
        this.adminApprovedAt = adminApprovedAt;
    }

    public Long getContactApprovedById() {
        return contactApprovedById;
    }

    public void setContactApprovedById(Long contactApprovedById) {
        this.contactApprovedById = contactApprovedById;
    }

    public LocalDateTime getContactApprovedAt() {
        return contactApprovedAt;
    }

    public void setContactApprovedAt(LocalDateTime contactApprovedAt) {
        this.contactApprovedAt = contactApprovedAt;
    }

    public boolean isInPersonVerified() {
        return inPersonVerified;
    }

    public void setInPersonVerified(boolean inPersonVerified) {
        this.inPersonVerified = inPersonVerified;
    }

    public LocalDateTime getDelayEndsAt() {
        return delayEndsAt;
    }

    public void setDelayEndsAt(LocalDateTime delayEndsAt) {
        this.delayEndsAt = delayEndsAt;
    }

    public String getCompletionCodeHash() {
        return completionCodeHash;
    }

    public void setCompletionCodeHash(String completionCodeHash) {
        this.completionCodeHash = completionCodeHash;
    }

    public LocalDateTime getCodeExpiresAt() {
        return codeExpiresAt;
    }

    public void setCodeExpiresAt(LocalDateTime codeExpiresAt) {
        this.codeExpiresAt = codeExpiresAt;
    }

    public boolean isCodeUsed() {
        return codeUsed;
    }

    public void setCodeUsed(boolean codeUsed) {
        this.codeUsed = codeUsed;
    }

    public String getCancelledBy() {
        return cancelledBy;
    }

    public void setCancelledBy(String cancelledBy) {
        this.cancelledBy = cancelledBy;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }
}
