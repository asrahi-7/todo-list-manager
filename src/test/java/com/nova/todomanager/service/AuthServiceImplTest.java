package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.ForbiddenException;
import com.nova.todomanager.exception.UnauthorizedException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Unit tests for registration + the admin-approval login rules.
 * The repository is mocked; BCrypt is real so password checks behave
 * exactly like production.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private ActivityService activityService;

    @Mock
    private ResetDelayGuard delayGuard;

    @Mock
    private PasswordResetService passwordResetService;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private AuthServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AuthServiceImpl(userRepository, encoder, activityService,
                delayGuard, passwordResetService);
    }

    private AppUser userWithStatus(AccountStatus status) {
        AppUser u = new AppUser("newuser", encoder.encode("secret123"), "New User",
                "new@example.com", Role.USER, status);
        try {
            java.lang.reflect.Field f = com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(u, 42L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return u;
    }

    private Dtos.RegisterRequest registerRequest(String username, String email,
                                                 String password, String confirm) {
        return new Dtos.RegisterRequest(username, "New User", email, password, confirm,
                "What is your favourite colour?", "Blue", null, null, null);
    }

    @Test
    void registerCreatesPendingAccount() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.existsByEmail(any())).thenReturn(false);
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.RegisterResponse r = service.register(
                registerRequest("newuser", "new@example.com", "secret123", "secret123"));

        assertEquals(AccountStatus.PENDING, r.user().status());
        assertEquals(Role.USER, r.user().role());
    }

    @Test
    void registerReturnsEightDigitRecoveryCodeAndStoresOnlyHashes() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.existsByEmail(any())).thenReturn(false);
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.RegisterResponse r = service.register(
                registerRequest("newuser", "new@example.com", "secret123", "secret123"));

        assertTrue(r.recoveryCode().matches("\\d{8}"),
                "recovery code must be 8 digits: " + r.recoveryCode());
        org.mockito.ArgumentCaptor<AppUser> captor =
                org.mockito.ArgumentCaptor.forClass(AppUser.class);
        org.mockito.Mockito.verify(userRepository).save(captor.capture());
        AppUser saved = captor.getValue();
        // Only hashes are stored, and they match the plain values.
        assertTrue(encoder.matches(r.recoveryCode(), saved.getRecoveryCodeHash()));
        assertTrue(encoder.matches("blue", saved.getSecurityAnswerHash()));
        assertEquals("What is your favourite colour?", saved.getSecurityQuestion());
    }

    @Test
    void registerRejectsMismatchedPasswords() {
        ApiException ex = assertThrows(ApiException.class, () -> service.register(
                registerRequest("u1", "u1@example.com", "secret123", "different")));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void registerRejectsDuplicateUsername() {
        when(userRepository.existsByUsername(any())).thenReturn(true);
        ApiException ex = assertThrows(ApiException.class, () -> service.register(
                registerRequest("rahi", "c@example.com", "secret123", "secret123")));
        assertEquals(409, ex.getStatus().value());
    }

    @Test
    void pendingUserCannotLogin() {
        when(userRepository.findByUsername("newuser"))
                .thenReturn(Optional.of(userWithStatus(AccountStatus.PENDING)));

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.login("newuser", "secret123"));
        assertTrue(ex.getMessage().contains("waiting for admin approval"));
    }

    @Test
    void rejectedUserCannotLogin() {
        when(userRepository.findByUsername("newuser"))
                .thenReturn(Optional.of(userWithStatus(AccountStatus.REJECTED)));

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.login("newuser", "secret123"));
        assertTrue(ex.getMessage().contains("was not approved"));
    }

    @Test
    void disabledUserCannotLogin() {
        when(userRepository.findByUsername("newuser"))
                .thenReturn(Optional.of(userWithStatus(AccountStatus.DISABLED)));

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.login("newuser", "secret123"));
        assertTrue(ex.getMessage().contains("disabled"));
    }

    @Test
    void activeUserCanLogin() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        when(userRepository.findByUsername("newuser")).thenReturn(Optional.of(active));

        Dtos.LoginResponse r = service.login("newuser", "secret123");

        assertNotNull(r.token());
        assertEquals(AccountStatus.ACTIVE, r.user().status());
    }

    @Test
    void wrongPasswordIsRejectedBeforeStatusCheck() {
        when(userRepository.findByUsername("newuser"))
                .thenReturn(Optional.of(userWithStatus(AccountStatus.PENDING)));

        // Wrong password -> generic 401, not the approval message.
        assertThrows(UnauthorizedException.class, () -> service.login("newuser", "wrongpass"));
    }

    /* ---------- Username change (profile edit) ---------- */

    @Test
    void usernameChangeSucceedsAndSessionSurvives() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        when(userRepository.findByUsername("newuser")).thenReturn(Optional.of(active));
        when(userRepository.findByUsername("renamed")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("new@example.com")).thenReturn(Optional.of(active));
        when(userRepository.findById(42L)).thenReturn(Optional.of(active));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.LoginResponse login = service.login("newuser", "secret123");
        Dtos.UserResponse updated = service.updateProfile(active,
                new Dtos.UpdateProfileRequest("New User", "new@example.com", "renamed"));

        assertEquals("renamed", updated.username());
        // The token is tied to the user id, so the session still works.
        AppUser me = service.requireUser("Bearer " + login.token());
        assertEquals("renamed", me.getUsername());
    }

    @Test
    void usernameChangeToTakenNameIsConflict() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        AppUser other = new AppUser("taken", "hash", "Other", "o@example.com",
                Role.USER, AccountStatus.ACTIVE);
        try {
            java.lang.reflect.Field f = com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(other, 99L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        when(userRepository.findByUsername("taken")).thenReturn(Optional.of(other));

        ApiException ex = assertThrows(ApiException.class, () -> service.updateProfile(active,
                new Dtos.UpdateProfileRequest("New User", "new@example.com", "taken")));
        assertEquals(409, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("already taken"));
    }

    /* ---------- Security redesign: trusted contact, notes keys, delay ---------- */

    @Test
    void registerWithTrustedContactStoresIt() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.existsByEmail(any())).thenReturn(false);
        when(passwordResetService.resolveTrustedContactId("rahi", null)).thenReturn(99L);
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.register(new Dtos.RegisterRequest("newuser", "New User", "n@example.com",
                "secret123", "secret123", "What is your favourite colour?", "Blue",
                "rahi", null, null));

        org.mockito.ArgumentCaptor<AppUser> captor =
                org.mockito.ArgumentCaptor.forClass(AppUser.class);
        org.mockito.Mockito.verify(userRepository).save(captor.capture());
        assertEquals(99L, captor.getValue().getTrustedContactId());
    }

    @Test
    void registerRejectsSelfAsTrustedContact() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.existsByEmail(any())).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class, () -> service.register(
                new Dtos.RegisterRequest("newuser", "New User", "n@example.com",
                        "secret123", "secret123", "What is your favourite colour?", "Blue",
                        "newuser", null, null)));
        assertTrue(ex.getMessage().contains("your own trusted contact"));
    }

    @Test
    void registerWithNotesKeysIssuesKeySetupToken() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.existsByEmail(any())).thenReturn(false);
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.RegisterResponse r = service.register(new Dtos.RegisterRequest(
                "newuser", "New User", "n@example.com", "secret123", "secret123",
                "What is your favourite colour?", "Blue", null, "c2FsdA==", "aXY=.Y3Q="));

        assertNotNull(r.keySetupToken());
        org.mockito.ArgumentCaptor<AppUser> captor =
                org.mockito.ArgumentCaptor.forClass(AppUser.class);
        org.mockito.Mockito.verify(userRepository).save(captor.capture());
        AppUser saved = captor.getValue();
        assertEquals("c2FsdA==", saved.getNotesKeySalt());
        assertEquals("aXY=.Y3Q=", saved.getWrappedDekPassword());
        // Only the token hash is stored.
        assertEquals(SecurityUtil.sha256Hex(r.keySetupToken()), saved.getKeySetupTokenHash());
    }

    @Test
    void registerRejectsHalfNotesKeySetup() {
        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(userRepository.existsByEmail(any())).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class, () -> service.register(
                new Dtos.RegisterRequest("newuser", "New User", "n@example.com",
                        "secret123", "secret123", "What is your favourite colour?", "Blue",
                        null, "c2FsdA==", null)));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void loginBlockedWhenResetReadyAfterDelay() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        when(userRepository.findByUsername("newuser")).thenReturn(Optional.of(active));
        org.mockito.Mockito.doThrow(new ForbiddenException(
                "Your password reset is ready to complete"))
                .when(delayGuard).assertLoginAllowed(active);

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> service.login("newuser", "secret123"));
        assertTrue(ex.getMessage().contains("ready to complete"));
    }

    @Test
    void loginResponseCarriesDelayBannerData() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        java.time.LocalDateTime ends = java.time.LocalDateTime.now().plusHours(5);
        when(userRepository.findByUsername("newuser")).thenReturn(Optional.of(active));
        when(delayGuard.delayEndsAt(active)).thenReturn(ends);

        Dtos.LoginResponse r = service.login("newuser", "secret123");

        assertEquals(ends, r.user().resetDelayEndsAt());
    }

    @Test
    void changePasswordMarksNotesLockedUntilRewrap() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        active.setNotesKeySalt("c2FsdA==");
        active.setWrappedDekPassword("aXY=.Y3Q=");

        service.changePassword(active, "secret123", "newsecret9");

        assertTrue(active.isNotesLocked());
        assertTrue(encoder.matches("newsecret9", active.getPasswordHash()));
    }

    @Test
    void dismissResetNoticeClearsBannerFlag() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        active.setResetNoticeAt(java.time.LocalDateTime.now());

        service.dismissResetNotice(active);

        assertEquals(null, active.getResetNoticeAt());
    }

    @Test
    void profileUpdateWithoutUsernameKeepsCurrentName() {
        AppUser active = userWithStatus(AccountStatus.ACTIVE);
        when(userRepository.findByEmail("new@example.com")).thenReturn(Optional.of(active));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.UserResponse updated = service.updateProfile(active,
                new Dtos.UpdateProfileRequest("Renamed Person", "new@example.com", null));

        assertEquals("newuser", updated.username());
        assertEquals("Renamed Person", updated.fullName());
    }
}
