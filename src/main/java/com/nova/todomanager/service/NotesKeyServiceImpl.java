package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the browser-wrapped notes keys. Every value handled here
 * is an opaque base64 blob produced by WebCrypto in the browser;
 * this class never sees a password, a recovery code, a derived
 * key, the DEK, or a plaintext note.
 */
@Service
public class NotesKeyServiceImpl implements NotesKeyService {

    private final UserRepository userRepository;
    private final NoteRepository noteRepository;
    private final ActivityService activityService;

    public NotesKeyServiceImpl(UserRepository userRepository,
                               NoteRepository noteRepository,
                               ActivityService activityService) {
        this.userRepository = userRepository;
        this.noteRepository = noteRepository;
        this.activityService = activityService;
    }

    @Override
    public Dtos.NotesKeysResponse getKeys(AppUser user) {
        return toResponse(user);
    }

    @Override
    @Transactional
    public Dtos.NotesKeysResponse setupKeys(AppUser user, Dtos.NotesKeysSetupRequest request) {
        if (user.hasNotesKeys()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Notes encryption is already set up for this account.");
        }
        user.setNotesKeySalt(request.salt());
        user.setWrappedDekPassword(request.wrappedDekPassword());
        user.setWrappedDekRecovery(request.wrappedDekRecovery());
        user.setNotesLocked(false);
        userRepository.save(user);
        activityService.log(user, ActivityAction.NOTES_ENCRYPTION_SETUP,
                "Set up end-to-end notes encryption (keys wrapped in the browser; "
                        + "the server only stores ciphertext)");
        return toResponse(user);
    }

    @Override
    @Transactional
    public Dtos.NotesKeysResponse rewrapPassword(AppUser user, Dtos.RewrapKeyRequest request) {
        requireKeys(user);
        boolean wasLocked = user.isNotesLocked();
        user.setWrappedDekPassword(request.wrappedKey());
        user.setNotesLocked(false);
        userRepository.save(user);
        if (wasLocked) {
            activityService.log(user, ActivityAction.NOTES_UNLOCKED,
                    "Unlocked the encrypted notes with the recovery code "
                            + "and rewrapped the notes key with the current password");
        }
        return toResponse(user);
    }

    @Override
    @Transactional
    public Dtos.NotesKeysResponse rewrapRecovery(AppUser user, Dtos.RewrapKeyRequest request) {
        requireKeys(user);
        user.setWrappedDekRecovery(request.wrappedKey());
        userRepository.save(user);
        activityService.log(user, ActivityAction.NOTES_ENCRYPTION_SETUP,
                "Stored the recovery-code wrap of the notes key "
                        + "(the code itself never changes)");
        return toResponse(user);
    }

    @Override
    @Transactional
    public void registerKeys(Dtos.RegisterKeysRequest request) {
        AppUser user = userRepository
                .findByKeySetupTokenHash(SecurityUtil.sha256Hex(request.keySetupToken().trim()))
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                        "This key-setup link is invalid or was already used. "
                                + "Log in and finish notes-encryption setup from the Notes tab."));
        user.setNotesKeySalt(request.salt());
        user.setWrappedDekPassword(request.wrappedDekPassword());
        user.setWrappedDekRecovery(request.wrappedDekRecovery());
        user.setNotesLocked(false);
        // Single use: the token dies here.
        user.setKeySetupTokenHash(null);
        userRepository.save(user);
        activityService.log(user, ActivityAction.NOTES_ENCRYPTION_SETUP,
                "Set up end-to-end notes encryption at registration "
                        + "(the recovery code wraps the notes key and can never be reset)");
    }

    @Override
    @Transactional
    public int deleteLockedNotes(AppUser user) {
        if (!user.isNotesLocked()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Your notes are not locked, so there is nothing to delete this way. "
                            + "Unlock them with your recovery code, or delete notes one by one.");
        }
        long count = noteRepository.countByOwnerIdAndEncryptedTrue(user.getId());
        noteRepository.deleteByOwnerIdAndEncryptedTrue(user.getId());
        user.setNotesLocked(false);
        userRepository.save(user);
        activityService.log(user, ActivityAction.NOTES_LOCKED_DELETED,
                "Manually deleted " + count + " locked note(s) "
                        + "(the encryption code was forgotten; the user chose to delete them)");
        return (int) count;
    }

    private void requireKeys(AppUser user) {
        if (!user.hasNotesKeys()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Notes encryption is not set up yet for this account.");
        }
    }

    private Dtos.NotesKeysResponse toResponse(AppUser user) {
        return new Dtos.NotesKeysResponse(
                user.getNotesKeySalt(), user.getWrappedDekPassword(),
                user.getWrappedDekRecovery(), user.hasNotesKeys(),
                user.isNotesLocked(), user.getCurrentKeyVersion());
    }
}
