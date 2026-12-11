package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.NotFoundException;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Note;
import com.nova.todomanager.repository.NoteRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Notes are encrypted in the browser. This service only stores
 * and returns ciphertext (plus legacy plaintext for accounts
 * whose encryption setup has not happened yet), so the activity
 * log never contains an encrypted note's title - the server does
 * not know it.
 */
@Service
public class NoteServiceImpl implements NoteService {

    private final NoteRepository noteRepository;
    private final ActivityService activityService;

    public NoteServiceImpl(NoteRepository noteRepository, ActivityService activityService) {
        this.noteRepository = noteRepository;
        this.activityService = activityService;
    }

    @Override
    public List<Dtos.NoteResponse> list(AppUser owner) {
        return noteRepository.findByOwnerIdOrderByIdDesc(owner.getId())
                .stream().map(Dtos.NoteResponse::from).toList();
    }

    @Override
    @Transactional
    public Dtos.NoteResponse create(AppUser owner, Dtos.NoteRequest request) {
        Note note = new Note(null, null, owner);
        applyPayload(owner, note, request, true);
        Note saved = noteRepository.save(note);
        activityService.log(owner, ActivityAction.NOTE_CREATED,
                saved.isEncrypted() ? "Created an encrypted note"
                        : "Created note '" + saved.getTitle() + "'");
        return Dtos.NoteResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.NoteResponse update(AppUser owner, Long id, Dtos.NoteRequest request) {
        Note note = findOwned(owner, id);
        boolean wasPlaintext = !note.isEncrypted();
        applyPayload(owner, note, request, false);
        Note saved = noteRepository.save(note);
        if (wasPlaintext && saved.isEncrypted()) {
            // One-time migration: the browser encrypted a legacy
            // plaintext note and uploaded the ciphertext.
            activityService.log(owner, ActivityAction.NOTES_MIGRATED,
                    "Migrated a note to encrypted form (the server now holds only ciphertext)");
        } else {
            activityService.log(owner, ActivityAction.NOTE_UPDATED,
                    saved.isEncrypted() ? "Updated an encrypted note"
                            : "Updated note '" + saved.getTitle() + "'");
        }
        return Dtos.NoteResponse.from(saved);
    }

    @Override
    @Transactional
    public void delete(AppUser owner, Long id) {
        Note note = findOwned(owner, id);
        boolean encrypted = note.isEncrypted();
        String title = note.getTitle();
        noteRepository.delete(note);
        activityService.log(owner, ActivityAction.NOTE_DELETED,
                encrypted ? "Deleted an encrypted note" : "Deleted note '" + title + "'");
    }

    /**
     * Validates and applies a note payload.
     * Encrypted payloads must carry ciphertext + IVs for the
     * owner's current key version. Plaintext payloads are only
     * accepted while the account has no encryption keys yet
     * (legacy state), and an encrypted note can never be
     * downgraded back to plaintext.
     */
    private void applyPayload(AppUser owner, Note note, Dtos.NoteRequest request, boolean creating) {
        if (request.encrypted()) {
            if (!owner.hasNotesKeys()) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Notes encryption is not set up for this account yet.");
            }
            if (isBlank(request.encryptedTitle()) || isBlank(request.titleIv())
                    || isBlank(request.encryptedContent()) || isBlank(request.contentIv())) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Encrypted notes must include ciphertext and IVs for title and content.");
            }
            if (request.keyVersion() != owner.getCurrentKeyVersion()) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "This note was encrypted with an out-of-date notes key. "
                                + "Log in again and retry.");
            }
            note.applyCiphertext(request.encryptedTitle(), request.titleIv(),
                    request.encryptedContent(), request.contentIv(), request.keyVersion());
            return;
        }
        // Plaintext path (legacy accounts only).
        if (note.isEncrypted()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "An encrypted note cannot be saved as plaintext.");
        }
        if (owner.hasNotesKeys()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Notes must be encrypted before they are sent to the server.");
        }
        if (isBlank(request.title())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Note title is required");
        }
        note.setTitle(request.title().trim());
        note.setContent(isBlank(request.content()) ? null : request.content().trim());
        note.setEncrypted(false);
        note.setKeyVersion(0);
    }

    private Note findOwned(AppUser owner, Long id) {
        return noteRepository.findByIdAndOwnerId(id, owner.getId())
                .orElseThrow(() -> new NotFoundException("Note not found"));
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
