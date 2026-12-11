package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

/**
 * Zero-knowledge notes keys. All cryptography happens in the
 * browser (WebCrypto): it generates a random data key (DEK),
 * encrypts notes with it, and wraps the DEK twice - once with a
 * key derived from the password (PBKDF2), once with a key derived
 * from the 8-digit recovery (encryption) code. This service only
 * stores and returns those opaque wrapped blobs; the server can
 * never unwrap them, so nobody - not even an admin - can read a
 * user's notes.
 *
 * The recovery code is issued once and can NEVER be reset or
 * regenerated. Password changes rewrap only the password wrap;
 * the code wrap stays untouched for the life of the DEK.
 */
public interface NotesKeyService {

    /** The stored wrapped keys for the logged-in user. */
    Dtos.NotesKeysResponse getKeys(AppUser user);

    /**
     * First-time setup for accounts that have no wrapped keys yet
     * (created before encryption shipped, or right after a
     * lost-both reset deleted the old notes and keys).
     */
    Dtos.NotesKeysResponse setupKeys(AppUser user, Dtos.NotesKeysSetupRequest request);

    /**
     * Store a fresh password wrap (password change, or unlock:
     * the browser unwrapped the DEK with the recovery code and
     * rewrapped it with the current password). Clears the locked
     * state.
     */
    Dtos.NotesKeysResponse rewrapPassword(AppUser user, Dtos.RewrapKeyRequest request);

    /**
     * Store the recovery-code wrap (finishing first-time setup
     * when the user enters their code). The code itself never
     * changes - this only stores the wrap the browser computed.
     */
    Dtos.NotesKeysResponse rewrapRecovery(AppUser user, Dtos.RewrapKeyRequest request);

    /**
     * One-time public upload right after registration (or after a
     * lost-both completion): the single-use keySetupToken proves
     * this browser just created the account / finished the reset.
     */
    void registerKeys(Dtos.RegisterKeysRequest request);

    /**
     * The user manually deletes their locked notes (their own
     * explicit choice, e.g. they truly forgot the encryption
     * code after an answer-only reset). The system never deletes
     * locked notes on its own in that path. Returns how many
     * notes were removed.
     */
    int deleteLockedNotes(AppUser user);
}
