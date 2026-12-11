package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * A note belonging to exactly one user (its owner).
 *
 * Notes are encrypted in the browser (zero-knowledge): the title
 * and content are encrypted with the user's data key (AES-GCM)
 * before they ever reach the server, so the database only holds
 * ciphertext plus the IVs. The plain {@code title}/{@code content}
 * columns only exist for notes created before encryption shipped;
 * the browser migrates those to ciphertext on first login and the
 * plain values are then cleared.
 *
 * Each note carries the {@code keyVersion} it was encrypted with.
 * A lost-both password reset (password path AND encryption code
 * lost) deletes the old encrypted notes and starts a fresh key
 * version, because the lost code can never be reset. An
 * answer-only reset keeps the notes locked and preserved until
 * the recovery code unlocks them.
 */
@Entity
@Table(name = "notes")
public class Note extends BaseEntity {

    /** Legacy plaintext title (null once the note is encrypted). */
    @Column(length = 200)
    private String title;

    /** Legacy plaintext content (null once the note is encrypted). */
    @Column(length = 5000)
    private String content;

    /** True when title/content live only as ciphertext below. */
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean encrypted;

    /** Base64 AES-GCM ciphertext of the title (browser-encrypted). */
    @Column(length = 2000)
    private String encryptedTitle;

    /** Base64 AES-GCM ciphertext of the content (browser-encrypted). */
    @Column(length = 20000)
    private String encryptedContent;

    /** Base64 IV used for the title ciphertext. */
    @Column(length = 100)
    private String titleIv;

    /** Base64 IV used for the content ciphertext. */
    @Column(length = 100)
    private String contentIv;

    /** Notes-key generation this note was encrypted with (0 = legacy plaintext). */
    @Column(nullable = false, columnDefinition = "integer not null default 0")
    private int keyVersion;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private AppUser owner;

    public Note() {
    }

    public Note(String title, String content, AppUser owner) {
        this.title = title;
        this.content = content;
        this.owner = owner;
    }

    /** Stores ciphertext and clears any plaintext (migration + new notes). */
    public void applyCiphertext(String encryptedTitle, String titleIv,
                                String encryptedContent, String contentIv, int keyVersion) {
        this.encryptedTitle = encryptedTitle;
        this.titleIv = titleIv;
        this.encryptedContent = encryptedContent;
        this.contentIv = contentIv;
        this.keyVersion = keyVersion;
        this.encrypted = true;
        this.title = null;
        this.content = null;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public boolean isEncrypted() {
        return encrypted;
    }

    public void setEncrypted(boolean encrypted) {
        this.encrypted = encrypted;
    }

    public String getEncryptedTitle() {
        return encryptedTitle;
    }

    public String getEncryptedContent() {
        return encryptedContent;
    }

    public String getTitleIv() {
        return titleIv;
    }

    public String getContentIv() {
        return contentIv;
    }

    public int getKeyVersion() {
        return keyVersion;
    }

    public void setKeyVersion(int keyVersion) {
        this.keyVersion = keyVersion;
    }

    public AppUser getOwner() {
        return owner;
    }

    public void setOwner(AppUser owner) {
        this.owner = owner;
    }
}
