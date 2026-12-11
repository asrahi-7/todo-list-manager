package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

import java.util.List;

/**
 * Note operations, always scoped to the logged-in owner. Notes
 * arrive browser-encrypted (ciphertext + IVs); the server stores
 * and returns ciphertext and can never read encrypted notes.
 * Plaintext is accepted only for legacy notes of accounts whose
 * encryption is not set up yet, and for the one-time migration
 * update that replaces plaintext with ciphertext.
 */
public interface NoteService {

    List<Dtos.NoteResponse> list(AppUser owner);

    Dtos.NoteResponse create(AppUser owner, Dtos.NoteRequest request);

    Dtos.NoteResponse update(AppUser owner, Long id, Dtos.NoteRequest request);

    void delete(AppUser owner, Long id);
}
