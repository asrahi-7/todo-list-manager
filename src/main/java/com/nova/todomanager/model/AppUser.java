package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A registered user. The password is never stored in plain text;
 * only its BCrypt hash is kept in the database.
 * Encapsulation: all fields are private, access is through getters/setters.
 *
 * Account life-cycle (see {@link AccountStatus}): self-registered users
 * start as PENDING and can only log in after an admin approves them.
 * Users created directly by an admin start as ACTIVE.
 */
@Entity
@Table(name = "app_users")
public class AppUser extends BaseEntity {

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    @Column(nullable = false)
    private String passwordHash;

    @Column(length = 100)
    private String fullName;

    @Column(unique = true, length = 150)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    /**
     * Zero-knowledge notes encryption. The browser generates a
     * random data key (DEK), encrypts notes with it locally, and
     * stores the DEK here only in wrapped (encrypted) form: wrapped
     * with a key derived from the password, and wrapped with a key
     * derived from the 8-digit recovery (encryption) code. The
     * server never sees the DEK, the password-derived keys, or
     * plaintext notes, so nobody - not even an admin - can read a
     * user's notes. The recovery code is issued once and can NEVER
     * be reset or regenerated: it wraps the DEK for the life of
     * that DEK. Password changes only rewrap the password wrap.
     * If the user forgets both the password path and the code (the
     * lost-both reset), the old encrypted notes are deleted and a
     * fresh DEK + fresh code start over; an answer-only reset keeps
     * the notes locked (preserved) until the code unlocks them.
     */
    @Column(length = 100)
    private String notesKeySalt;

    @Column(length = 500)
    private String wrappedDekPassword;

    @Column(length = 500)
    private String wrappedDekRecovery;

    /**
     * One-time token (SHA-256 hash) that lets the browser upload the
     * recovery-code-wrapped DEK right after registration, before the
     * account is approved and can log in. Consumed on first use.
     */
    @Column(length = 100)
    private String keySetupTokenHash;

    /**
     * True when the password wrap of the notes key is stale: after
     * a security-answer reset (or a password change whose rewrap
     * did not finish). The notes stay locked - preserved, never
     * auto-deleted - until the recovery code unlocks them and the
     * browser rewraps the key with the current password.
     */
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean notesLocked;

    /** Notes-key generation: notes carry the version they were encrypted with. */
    @Column(nullable = false, columnDefinition = "integer not null default 1")
    private int currentKeyVersion = 1;

    /**
     * PENDING / ACTIVE / REJECTED / DISABLED.
     * The column default keeps old databases (created before this field
     * existed) working when Hibernate updates the schema.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20,
            columnDefinition = "varchar(20) not null default 'ACTIVE'")
    private AccountStatus status = AccountStatus.ACTIVE;

    /**
     * Password recovery without email: at registration the user picks
     * a security question and an 8-digit recovery code is generated.
     * Only BCrypt hashes of the answer and the code are stored, never
     * the plain values. Both are null for accounts created before this
     * feature existed (those users set them in Profile, or ask the
     * admin to reset their password).
     */
    @Column(length = 200)
    private String securityQuestion;

    @Column(length = 100)
    private String securityAnswerHash;

    @Column(length = 100)
    private String recoveryCodeHash;

    /**
     * Trusted contact for the "lost both" password reset: another
     * user of this system chosen by this user. If the user loses
     * both the security answer and the recovery code, a reset needs
     * an admin approval AND this contact's approval (two different
     * people), followed by a 24-hour delay during which the old
     * password still works and the user can cancel. Null = none set.
     */
    private Long trustedContactId;

    /**
     * Set when a lost-both reset completes; the next login shows a
     * banner ("your password was reset with admin + trusted-contact
     * approval on ...") until the user dismisses it.
     */
    private java.time.LocalDateTime resetNoticeAt;

    public AppUser() {
    }

    public AppUser(String username, String passwordHash, String fullName, Role role) {
        this(username, passwordHash, fullName, null, role, AccountStatus.ACTIVE);
    }

    public AppUser(String username, String passwordHash, String fullName, String email,
                   Role role, AccountStatus status) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.email = email;
        this.role = role;
        this.status = status == null ? AccountStatus.ACTIVE : status;
    }

    /** Polymorphism-friendly helper: callers can ask the object itself. */
    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    /** Only ACTIVE accounts may log in and use the API. */
    public boolean canLogin() {
        return status != null && status.canLogin();
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = (email == null || email.isBlank()) ? null : email.trim();
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public void setStatus(AccountStatus status) {
        this.status = status == null ? AccountStatus.ACTIVE : status;
    }

    public String getSecurityQuestion() {
        return securityQuestion;
    }

    public void setSecurityQuestion(String securityQuestion) {
        this.securityQuestion = securityQuestion;
    }

    public String getSecurityAnswerHash() {
        return securityAnswerHash;
    }

    public void setSecurityAnswerHash(String securityAnswerHash) {
        this.securityAnswerHash = securityAnswerHash;
    }

    public String getRecoveryCodeHash() {
        return recoveryCodeHash;
    }

    public void setRecoveryCodeHash(String recoveryCodeHash) {
        this.recoveryCodeHash = recoveryCodeHash;
    }

    /** True when this account can use the forgot-password flow. */
    public boolean hasSecurityQuestion() {
        return securityQuestion != null && !securityQuestion.isBlank()
                && securityAnswerHash != null;
    }

    public Long getTrustedContactId() {
        return trustedContactId;
    }

    public void setTrustedContactId(Long trustedContactId) {
        this.trustedContactId = trustedContactId;
    }

    public java.time.LocalDateTime getResetNoticeAt() {
        return resetNoticeAt;
    }

    public void setResetNoticeAt(java.time.LocalDateTime resetNoticeAt) {
        this.resetNoticeAt = resetNoticeAt;
    }

    public String getNotesKeySalt() {
        return notesKeySalt;
    }

    public void setNotesKeySalt(String notesKeySalt) {
        this.notesKeySalt = notesKeySalt;
    }

    public String getWrappedDekPassword() {
        return wrappedDekPassword;
    }

    public void setWrappedDekPassword(String wrappedDekPassword) {
        this.wrappedDekPassword = wrappedDekPassword;
    }

    public String getWrappedDekRecovery() {
        return wrappedDekRecovery;
    }

    public void setWrappedDekRecovery(String wrappedDekRecovery) {
        this.wrappedDekRecovery = wrappedDekRecovery;
    }

    public String getKeySetupTokenHash() {
        return keySetupTokenHash;
    }

    public void setKeySetupTokenHash(String keySetupTokenHash) {
        this.keySetupTokenHash = keySetupTokenHash;
    }

    public boolean isNotesLocked() {
        return notesLocked;
    }

    public void setNotesLocked(boolean notesLocked) {
        this.notesLocked = notesLocked;
    }

    public int getCurrentKeyVersion() {
        return currentKeyVersion;
    }

    public void setCurrentKeyVersion(int currentKeyVersion) {
        this.currentKeyVersion = currentKeyVersion;
    }

    /** True when wrapped notes keys have been set up for this account. */
    public boolean hasNotesKeys() {
        return notesKeySalt != null && wrappedDekPassword != null;
    }
}
