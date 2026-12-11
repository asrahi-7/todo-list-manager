package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.ActivityRepository;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import com.nova.todomanager.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/** Unit tests for the admin approval-flow rules. */
@ExtendWith(MockitoExtension.class)
class AdminServiceImplTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private TodoRepository todoRepository;
    @Mock
    private NoteRepository noteRepository;
    @Mock
    private TagRepository tagRepository;
    @Mock
    private ActivityRepository activityRepository;
    @Mock
    private ActivityService activityService;
    @Mock
    private com.nova.todomanager.repository.PasswordResetTokenRepository passwordResetTokenRepository;
    @Mock
    private com.nova.todomanager.repository.ResetRequestRepository resetRequestRepository;
    @Mock
    private PasswordResetService passwordResetService;

    private AdminServiceImpl service;
    private AppUser admin;

    @BeforeEach
    void setUp() {
        service = new AdminServiceImpl(userRepository, todoRepository, noteRepository,
                tagRepository, activityRepository, passwordResetTokenRepository,
                resetRequestRepository, new BCryptPasswordEncoder(), activityService,
                passwordResetService);
        admin = new AppUser("admin", "hash", "Administrator", Role.ADMIN);
        setId(admin, 1L);
    }

    private AppUser target(AccountStatus status) {
        AppUser u = new AppUser("guest", "hash", "Guest", "g@example.com", Role.USER, status);
        setId(u, 7L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(u));
        lenient().when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return u;
    }

    /** Entities get their id from the database; tests set it by reflection. */
    private static void setId(AppUser user, Long id) {
        try {
            java.lang.reflect.Field f = com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(user, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void approveMovesPendingToActive() {
        target(AccountStatus.PENDING);
        Dtos.UserResponse r = service.approve(admin, 7L);
        assertEquals(AccountStatus.ACTIVE, r.status());
    }

    @Test
    void rejectMovesPendingToRejected() {
        target(AccountStatus.PENDING);
        Dtos.UserResponse r = service.reject(admin, 7L);
        assertEquals(AccountStatus.REJECTED, r.status());
    }

    @Test
    void approveRefusesNonPendingAccount() {
        target(AccountStatus.ACTIVE);
        ApiException ex = assertThrows(ApiException.class, () -> service.approve(admin, 7L));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void enableRefusesPendingAccount() {
        target(AccountStatus.PENDING);
        ApiException ex = assertThrows(ApiException.class,
                () -> service.setEnabled(admin, 7L, true));
        assertTrue(ex.getMessage().contains("Approve"));
    }

    @Test
    void disableAndEnableActiveAccount() {
        target(AccountStatus.ACTIVE);
        Dtos.UserResponse disabled = service.setEnabled(admin, 7L, false);
        assertEquals(AccountStatus.DISABLED, disabled.status());

        target(AccountStatus.DISABLED);
        Dtos.UserResponse enabled = service.setEnabled(admin, 7L, true);
        assertEquals(AccountStatus.ACTIVE, enabled.status());
    }

    @Test
    void adminCreatedUserStartsActive() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.UserResponse r = service.createUser(admin, new Dtos.CreateUserRequest(
                "madebyadmin", "secret123", "Made By Admin", null, Role.USER));

        assertEquals(AccountStatus.ACTIVE, r.status());
    }

    /* ---------- Multiple admins: role change + password reset ---------- */

    @Test
    void promoteUserToAdmin() {
        target(AccountStatus.ACTIVE);
        Dtos.UserResponse r = service.setRole(admin, 7L, Role.ADMIN);
        assertEquals(Role.ADMIN, r.role());
    }

    @Test
    void demoteAdminToUserWhenAnotherAdminRemains() {
        AppUser otherAdmin = new AppUser("admin2", "hash", "Admin Two", "a2@example.com",
                Role.ADMIN, AccountStatus.ACTIVE);
        setId(otherAdmin, 7L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(otherAdmin));
        lenient().when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.countByRole(Role.ADMIN)).thenReturn(2L);

        Dtos.UserResponse r = service.setRole(admin, 7L, Role.USER);
        assertEquals(Role.USER, r.role());
    }

    @Test
    void adminCannotDemoteSelf() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(admin));
        ApiException ex = assertThrows(ApiException.class,
                () -> service.setRole(admin, 1L, Role.USER));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void lastAdminCannotBeDemoted() {
        AppUser otherAdmin = new AppUser("admin2", "hash", "Admin Two", "a2@example.com",
                Role.ADMIN, AccountStatus.ACTIVE);
        setId(otherAdmin, 7L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(otherAdmin));
        when(userRepository.countByRole(Role.ADMIN)).thenReturn(1L);

        ApiException ex = assertThrows(ApiException.class,
                () -> service.setRole(admin, 7L, Role.USER));
        assertTrue(ex.getMessage().contains("At least one admin"));
    }

    /* ---------- Admins can never set a password ---------- */

    @Test
    void unlockResetAttemptsNeverTouchesThePassword() {
        AppUser u = target(AccountStatus.ACTIVE);
        String before = u.getPasswordHash();

        service.unlockResetAttempts(admin, 7L);

        // Only the try-limit is cleared; the password hash is untouched.
        org.mockito.Mockito.verify(passwordResetService).unlockAttempts(admin, "guest");
        assertEquals(before, u.getPasswordHash());
    }

    @Test
    void deleteUserAlsoRemovesResetRequestsAndContactLinks() {
        AppUser u = target(AccountStatus.ACTIVE);
        AppUser dependent = new AppUser("dep", "hash", "Dep", "d@example.com",
                Role.USER, AccountStatus.ACTIVE);
        setId(dependent, 9L);
        dependent.setTrustedContactId(7L);
        when(userRepository.findByTrustedContactId(7L)).thenReturn(java.util.List.of(dependent));

        service.deleteUser(admin, 7L);

        org.mockito.Mockito.verify(resetRequestRepository).deleteByUserId(7L);
        org.mockito.Mockito.verify(passwordResetTokenRepository).deleteByUserId(7L);
        org.mockito.Mockito.verify(userRepository).delete(u);
        // The dependent user loses the deleted trusted contact.
        assertEquals(null, dependent.getTrustedContactId());
    }
}
