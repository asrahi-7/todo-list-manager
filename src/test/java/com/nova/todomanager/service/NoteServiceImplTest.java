package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Note;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.NoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for encrypted notes: the server stores ciphertext
 * only, never downgrades an encrypted note to plaintext, and the
 * audit log never contains an encrypted note's title.
 */
@ExtendWith(MockitoExtension.class)
class NoteServiceImplTest {

    @Mock
    private NoteRepository noteRepository;
    @Mock
    private ActivityService activityService;

    private NoteServiceImpl service;
    private AppUser owner;

    @BeforeEach
    void setUp() {
        service = new NoteServiceImpl(noteRepository, activityService);
        owner = new AppUser("rahi", "hash", "Rahi", "r@example.com",
                Role.USER, AccountStatus.ACTIVE);
        try {
            java.lang.reflect.Field f =
                    com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(owner, 7L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        org.mockito.Mockito.lenient().when(noteRepository.save(any()))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private void giveKeys() {
        owner.setNotesKeySalt("c2FsdA==");
        owner.setWrappedDekPassword("aXY=.Y3Q=");
        owner.setWrappedDekRecovery("aXY=.Y3Q=");
    }

    private Dtos.NoteRequest encryptedPayload(int keyVersion) {
        return new Dtos.NoteRequest(null, null, true,
                "Y2lwaGVyVGl0bGU=", "aXYx", "Y2lwaGVyQ29udGVudA==", "aXYy", keyVersion);
    }

    private Dtos.NoteRequest plaintextPayload() {
        return new Dtos.NoteRequest("Secret title", "Secret body",
                false, null, null, null, null, 0);
    }

    @Test
    void encryptedCreateStoresCiphertextOnly() {
        giveKeys();

        Dtos.NoteResponse r = service.create(owner, encryptedPayload(1));

        assertTrue(r.encrypted());
        assertNull(r.title());
        assertNull(r.content());
        assertEquals("Y2lwaGVyVGl0bGU=", r.encryptedTitle());
        // The audit log must not leak the (unknown) title.
        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(activityService).log(eq(owner), eq(ActivityAction.NOTE_CREATED), details.capture());
        assertFalse(details.getValue().contains("Secret"));
    }

    @Test
    void plaintextCreateAllowedOnlyBeforeKeySetup() {
        Dtos.NoteResponse r = service.create(owner, plaintextPayload());
        assertFalse(r.encrypted());
        assertEquals("Secret title", r.title());
    }

    @Test
    void plaintextCreateRejectedOnceKeysExist() {
        giveKeys();
        ApiException ex = assertThrows(ApiException.class,
                () -> service.create(owner, plaintextPayload()));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void encryptedCreateRejectedWithoutKeys() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service.create(owner, encryptedPayload(1)));
        assertTrue(ex.getMessage().contains("not set up"));
    }

    @Test
    void encryptedCreateRejectedForStaleKeyVersion() {
        giveKeys();
        ApiException ex = assertThrows(ApiException.class,
                () -> service.create(owner, encryptedPayload(99)));
        assertTrue(ex.getMessage().contains("out-of-date"));
    }

    @Test
    void migrationUpdateEncryptsLegacyNote() {
        giveKeys();
        Note legacy = new Note("Old title", "Old body", owner);
        when(noteRepository.findByIdAndOwnerId(5L, 7L)).thenReturn(Optional.of(legacy));

        Dtos.NoteResponse r = service.update(owner, 5L, encryptedPayload(1));

        assertTrue(r.encrypted());
        assertNull(r.title());
        verify(activityService).log(eq(owner), eq(ActivityAction.NOTES_MIGRATED), any());
    }

    @Test
    void encryptedNoteCannotBeDowngradedToPlaintext() {
        giveKeys();
        Note note = new Note(null, null, owner);
        note.applyCiphertext("Y3Q=", "aXY=", "Y3Q=", "aXY=", 1);
        when(noteRepository.findByIdAndOwnerId(5L, 7L)).thenReturn(Optional.of(note));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.update(owner, 5L, plaintextPayload()));
        assertTrue(ex.getMessage().contains("cannot be saved as plaintext"));
    }

    @Test
    void deleteEncryptedNoteLogsGenerically() {
        Note note = new Note(null, null, owner);
        note.applyCiphertext("Y3Q=", "aXY=", "Y3Q=", "aXY=", 1);
        when(noteRepository.findByIdAndOwnerId(5L, 7L)).thenReturn(Optional.of(note));

        service.delete(owner, 5L);

        verify(activityService).log(eq(owner), eq(ActivityAction.NOTE_DELETED),
                eq("Deleted an encrypted note"));
    }
}
