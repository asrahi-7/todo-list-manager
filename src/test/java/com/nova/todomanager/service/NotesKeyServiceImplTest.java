package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
 * Unit tests for the zero-knowledge notes keys. The service only
 * stores opaque browser-wrapped blobs; the recovery code itself
 * is never seen here and can never be reset.
 */
@ExtendWith(MockitoExtension.class)
class NotesKeyServiceImplTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private NoteRepository noteRepository;
    @Mock
    private ActivityService activityService;

    private NotesKeyServiceImpl service;
    private AppUser user;

    @BeforeEach
    void setUp() {
        service = new NotesKeyServiceImpl(userRepository, noteRepository, activityService);
        user = new AppUser("rahi", "hash", "Rahi", "r@example.com",
                Role.USER, AccountStatus.ACTIVE);
        try {
            java.lang.reflect.Field f =
                    com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(user, 7L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void giveKeys() {
        user.setNotesKeySalt("c2FsdA==");
        user.setWrappedDekPassword("aXY=.Y3Q=");
        user.setWrappedDekRecovery("aXY=.Y3Q=");
    }

    @Test
    void setupStoresWrapsAndLogs() {
        Dtos.NotesKeysResponse r = service.setupKeys(user,
                new Dtos.NotesKeysSetupRequest("c2FsdA==", "aXY=.Y3Q=", "aXY=.Y3Q="));

        assertTrue(r.hasKeys());
        assertEquals("c2FsdA==", user.getNotesKeySalt());
        assertFalse(user.isNotesLocked());
        verify(activityService).log(eq(user), eq(ActivityAction.NOTES_ENCRYPTION_SETUP), any());
    }

    @Test
    void setupTwiceIsRejected() {
        giveKeys();
        ApiException ex = assertThrows(ApiException.class, () -> service.setupKeys(user,
                new Dtos.NotesKeysSetupRequest("c2FsdA==", "aXY=.Y3Q=", null)));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void rewrapPasswordUnlocksLockedNotes() {
        giveKeys();
        user.setNotesLocked(true);

        Dtos.NotesKeysResponse r = service.rewrapPassword(user,
                new Dtos.RewrapKeyRequest("bmV3.aXY="));

        assertEquals("bmV3.aXY=", user.getWrappedDekPassword());
        assertFalse(r.notesLocked());
        verify(activityService).log(eq(user), eq(ActivityAction.NOTES_UNLOCKED), any());
    }

    @Test
    void rewrapPasswordKeepsRecoveryWrapUntouched() {
        giveKeys();
        String recoveryBefore = user.getWrappedDekRecovery();

        service.rewrapPassword(user, new Dtos.RewrapKeyRequest("bmV3.aXY="));

        // Password changes never touch the code wrap: the code is permanent.
        assertEquals(recoveryBefore, user.getWrappedDekRecovery());
    }

    @Test
    void rewrapRecoveryStoresWrap() {
        giveKeys();
        user.setWrappedDekRecovery(null);

        service.rewrapRecovery(user, new Dtos.RewrapKeyRequest("cmVj.aXY="));

        assertEquals("cmVj.aXY=", user.getWrappedDekRecovery());
    }

    @Test
    void rewrapWithoutKeysIsRejected() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service.rewrapPassword(user, new Dtos.RewrapKeyRequest("aXY=.Y3Q=")));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void registerKeysConsumesTheOneTimeToken() {
        user.setKeySetupTokenHash(SecurityUtil.sha256Hex("plaintoken"));
        when(userRepository.findByKeySetupTokenHash(SecurityUtil.sha256Hex("plaintoken")))
                .thenReturn(Optional.of(user));

        service.registerKeys(new Dtos.RegisterKeysRequest(
                "plaintoken", "c2FsdA==", "aXY=.Y3Q=", "aXY=.Y3Q="));

        assertTrue(user.hasNotesKeys());
        assertNull(user.getKeySetupTokenHash());
    }

    @Test
    void registerKeysRejectsUnknownToken() {
        when(userRepository.findByKeySetupTokenHash(any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.registerKeys(
                new Dtos.RegisterKeysRequest("badtoken", "c2FsdA==", "aXY=.Y3Q=", "aXY=.Y3Q=")));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void deleteLockedNotesRequiresLockedState() {
        giveKeys();
        user.setNotesLocked(false);

        ApiException ex = assertThrows(ApiException.class,
                () -> service.deleteLockedNotes(user));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void deleteLockedNotesRemovesCiphertextAndUnlocks() {
        giveKeys();
        user.setNotesLocked(true);
        when(noteRepository.countByOwnerIdAndEncryptedTrue(7L)).thenReturn(3L);

        int deleted = service.deleteLockedNotes(user);

        assertEquals(3, deleted);
        verify(noteRepository).deleteByOwnerIdAndEncryptedTrue(7L);
        assertFalse(user.isNotesLocked());
        verify(activityService).log(eq(user), eq(ActivityAction.NOTES_LOCKED_DELETED), any());
    }
}
