package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * A single-use password-reset token issued after the user proves
 * their identity with the 8-digit recovery code OR the answer to
 * their security question. Only the SHA-256 hash of the token is
 * stored; the plain token is shown to the browser once. Tokens
 * expire after 10 minutes and stop working after one use.
 */
@Entity
@Table(name = "password_reset_tokens")
public class PasswordResetToken extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private AppUser user;

    @Column(nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private boolean used;

    /**
     * How identity was proved: "CODE" (8-digit recovery code) or
     * "ANSWER" (security question). It matters for encrypted notes:
     * a CODE reset can rewrap the notes key, an ANSWER reset leaves
     * the notes locked until the code is entered.
     */
    @Column(length = 20)
    private String proofType;

    public PasswordResetToken() {
    }

    public PasswordResetToken(AppUser user, String tokenHash, LocalDateTime expiresAt) {
        this(user, tokenHash, expiresAt, null);
    }

    public PasswordResetToken(AppUser user, String tokenHash, LocalDateTime expiresAt,
                              String proofType) {
        this.user = user;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.used = false;
        this.proofType = proofType;
    }

    public String getProofType() {
        return proofType;
    }

    /** A token works only once and only before its expiry time. */
    public boolean isUsableAt(LocalDateTime now) {
        return !used && expiresAt != null && now.isBefore(expiresAt);
    }

    public AppUser getUser() {
        return user;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public boolean isUsed() {
        return used;
    }

    public void setUsed(boolean used) {
        this.used = used;
    }
}
