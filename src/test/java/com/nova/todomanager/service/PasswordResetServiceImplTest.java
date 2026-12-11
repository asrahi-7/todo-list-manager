package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.PasswordResetToken;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.PasswordResetTokenRepository;
import com.nova.todomanager.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the forgot-password system (security question +
 * 8-digit recovery code + single-use reset token + rate limiting).
 * Repositories are mocked; BCrypt is real.
 */
@ExtendWith(MockitoExtension.class)
class PasswordResetServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordResetTokenRepository tokenRepository;

    @Mock
    private ActivityService activityService;

    @Mock
    private AuthService authService;

    @Mock
    private ResetDelayGuard delayGuard;

    @Mock
    private ResetRequestService resetRequestService;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private PasswordResetServiceImpl service;
    private AppUser user;

    @BeforeEach
    void setUp() {
        service = new PasswordResetServiceImpl(userRepository, tokenRepository,
                encoder, activityService, authService, delayGuard, resetRequestService);
        user = new AppUser("rahi", encoder.encode("testrahi1"), "Rahi",
                "rahi@example.com", Role.USER, AccountStatus.ACTIVE);
        setId(user, 7L);
        user.setSecurityQuestion("What is your university name?");
        user.setSecurityAnswerHash(encoder.encode("testuniversity"));
        user.setRecoveryCodeHash(encoder.encode("33334444"));
    }

    private void setId(AppUser u, long id) {
        try {
            java.lang.reflect.Field f =
                    com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(u, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /* ---------- Step 1: start ---------- */

    @Test
    void startReturnsSecurityQuestion() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));

        Dtos.ForgotStartResponse r = service.startForgot("rahi");

        assertEquals("What is your university name?", r.securityQuestion());
    }

    @Test
    void startUnknownUserGivesContactAdminMessage() {
        when(userRepository.findByUsername("nobody")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.startForgot("nobody"));
        assertEquals(404, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("asrahi420@gmail.com"));
    }

    @Test
    void startLegacyUserWithoutQuestionGivesContactAdminMessage() {
        AppUser legacy = new AppUser("old", encoder.encode("old12345"), "Old",
                "old@example.com", Role.USER, AccountStatus.ACTIVE);
        when(userRepository.findByUsername("old")).thenReturn(Optional.of(legacy));

        ApiException ex = assertThrows(ApiException.class, () -> service.startForgot("old"));
        assertTrue(ex.getMessage().contains("no security question"));
        assertTrue(ex.getMessage().contains("asrahi420@gmail.com"));
    }

    /* ---------- Step 2: verify ---------- */

    @Test
    void correctAnswerIssuesResetToken() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));

        // Answer matching is case/space-insensitive.
        Dtos.ForgotVerifyResponse r = service.verifyForgot(
                new Dtos.ForgotVerifyRequest("rahi", null, "  TestUniversity "));

        assertTrue(r.resetToken() != null && r.resetToken().length() >= 32);
        // The proof type tells the browser how notes will behave.
        assertEquals("ANSWER", r.proofType());
        ArgumentCaptor<PasswordResetToken> captor =
                ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokenRepository).save(captor.capture());
        // Only the hash is stored.
        assertEquals(SecurityUtil.sha256Hex(r.resetToken()), captor.getValue().getTokenHash());
        assertFalse(captor.getValue().isUsed());
        assertEquals("ANSWER", captor.getValue().getProofType());
    }

    @Test
    void correctRecoveryCodeIssuesResetToken() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));

        Dtos.ForgotVerifyResponse r = service.verifyForgot(
                new Dtos.ForgotVerifyRequest("rahi", "33334444", null));

        assertTrue(r.resetToken() != null && !r.resetToken().isBlank());
        assertEquals("CODE", r.proofType());
    }

    @Test
    void seededAdminCodeWorks() {
        AppUser admin = new AppUser("admin", encoder.encode("testadmin1"), "Administrator",
                "admin@todomanager.local", Role.ADMIN, AccountStatus.ACTIVE);
        admin.setSecurityQuestion("What is your favourite subject?");
        admin.setSecurityAnswerHash(encoder.encode("testsubject"));
        admin.setRecoveryCodeHash(encoder.encode("11112222"));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(admin));

        Dtos.ForgotVerifyResponse r = service.verifyForgot(
                new Dtos.ForgotVerifyRequest("admin", "11112222", null));

        assertTrue(r.resetToken() != null && !r.resetToken().isBlank());
    }

    @Test
    void wrongAnswerAndWrongCodeAreRejectedWithContactMessage() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));

        ApiException ex = assertThrows(ApiException.class, () -> service.verifyForgot(
                new Dtos.ForgotVerifyRequest("rahi", "00000000", "wrong answer")));
        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("not correct"));
        assertTrue(ex.getMessage().contains("asrahi420@gmail.com"));
    }

    @Test
    void fiveFailuresLockFurtherTries() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));

        for (int i = 0; i < 5; i++) {
            assertThrows(ApiException.class, () -> service.verifyForgot(
                    new Dtos.ForgotVerifyRequest("rahi", null, "wrong")));
        }
        // Even the correct answer is now refused (rate limit).
        ApiException ex = assertThrows(ApiException.class, () -> service.verifyForgot(
                new Dtos.ForgotVerifyRequest("rahi", null, "testuniversity")));
        assertEquals(429, ex.getStatus().value());
        assertTrue(ex.getMessage().contains("asrahi420@gmail.com"));
    }

    /* ---------- Step 3: reset ---------- */

    private PasswordResetToken tokenFor(String plainToken, LocalDateTime expiresAt, boolean used) {
        PasswordResetToken t = new PasswordResetToken(user,
                SecurityUtil.sha256Hex(plainToken), expiresAt);
        t.setUsed(used);
        return t;
    }

    @Test
    void resetChangesPasswordAndInvalidatesSessions() {
        PasswordResetToken token = tokenFor("plaintoken", LocalDateTime.now().plusMinutes(5), false);
        when(tokenRepository.findByTokenHash(SecurityUtil.sha256Hex("plaintoken")))
                .thenReturn(Optional.of(token));

        service.resetPassword(new Dtos.ForgotResetRequest("plaintoken", "newpass9", "newpass9"));

        assertTrue(encoder.matches("newpass9", user.getPasswordHash()));
        assertFalse(encoder.matches("testrahi1", user.getPasswordHash()));
        assertTrue(token.isUsed());
        verify(authService).invalidateSessions(7L);
    }

    @Test
    void resetTokenIsSingleUse() {
        PasswordResetToken token = tokenFor("plaintoken", LocalDateTime.now().plusMinutes(5), true);
        when(tokenRepository.findByTokenHash(SecurityUtil.sha256Hex("plaintoken")))
                .thenReturn(Optional.of(token));

        ApiException ex = assertThrows(ApiException.class, () -> service.resetPassword(
                new Dtos.ForgotResetRequest("plaintoken", "newpass9", "newpass9")));
        assertTrue(ex.getMessage().contains("already used"));
    }

    @Test
    void expiredResetTokenIsRejected() {
        PasswordResetToken token = tokenFor("plaintoken", LocalDateTime.now().minusMinutes(1), false);
        when(tokenRepository.findByTokenHash(SecurityUtil.sha256Hex("plaintoken")))
                .thenReturn(Optional.of(token));

        ApiException ex = assertThrows(ApiException.class, () -> service.resetPassword(
                new Dtos.ForgotResetRequest("plaintoken", "newpass9", "newpass9")));
        assertTrue(ex.getMessage().contains("expired"));
    }

    @Test
    void unknownResetTokenIsRejected() {
        when(tokenRepository.findByTokenHash(any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.resetPassword(
                new Dtos.ForgotResetRequest("nosuchtoken", "newpass9", "newpass9")));
        assertTrue(ex.getMessage().contains("invalid or has expired"));
    }

    @Test
    void resetRejectsMismatchedPasswords() {
        ApiException ex = assertThrows(ApiException.class, () -> service.resetPassword(
                new Dtos.ForgotResetRequest("plaintoken", "newpass9", "different")));
        assertEquals(400, ex.getStatus().value());
    }

    /* ---------- Profile security settings ---------- */

    // There is deliberately no regenerate-code test: the recovery
    // (encryption) code can never be reset or regenerated.

    @Test
    void resetLocksNotesAndCancelsLostBothRequest() {
        user.setNotesKeySalt("c2FsdA==");
        user.setWrappedDekPassword("aXY=.Y3Q=");
        PasswordResetToken token = tokenFor("plaintoken", LocalDateTime.now().plusMinutes(5), false);
        when(tokenRepository.findByTokenHash(SecurityUtil.sha256Hex("plaintoken")))
                .thenReturn(Optional.of(token));

        service.resetPassword(new Dtos.ForgotResetRequest("plaintoken", "newpass9", "newpass9"));

        // Notes stay locked until the browser rewraps the key.
        assertTrue(user.isNotesLocked());
        verify(resetRequestService).cancelActiveForUser(
                org.mockito.ArgumentMatchers.eq(user), any());
    }

    @Test
    void adminUnlockClearsTheTryLockout() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));
        for (int i = 0; i < 5; i++) {
            assertThrows(ApiException.class, () -> service.verifyForgot(
                    new Dtos.ForgotVerifyRequest("rahi", null, "wrong")));
        }
        AppUser admin = new AppUser("admin", "hash", "Administrator", Role.ADMIN);
        service.unlockAttempts(admin, "rahi");

        // The correct answer works again after the unlock.
        Dtos.ForgotVerifyResponse r = service.verifyForgot(
                new Dtos.ForgotVerifyRequest("rahi", null, "testuniversity"));
        assertTrue(r.resetToken() != null && !r.resetToken().isBlank());
    }

    @Test
    void trustedContactUpdateRequiresPasswordAndActiveContact() {
        AppUser contact = new AppUser("mim", "hash", "Mim", "m@example.com",
                Role.USER, AccountStatus.ACTIVE);
        setId(contact, 8L);
        when(userRepository.findByUsername("mim")).thenReturn(Optional.of(contact));
        when(userRepository.findById(8L)).thenReturn(Optional.of(contact));

        Dtos.SecurityInfoResponse info = service.updateTrustedContact(user,
                new Dtos.TrustedContactRequest("testrahi1", "mim"));

        assertEquals(8L, user.getTrustedContactId());
        assertEquals("mim", info.trustedContactUsername());
    }

    @Test
    void trustedContactCannotBeSelf() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));

        ApiException ex = assertThrows(ApiException.class, () -> service.updateTrustedContact(
                user, new Dtos.TrustedContactRequest("testrahi1", "rahi")));
        assertTrue(ex.getMessage().contains("your own trusted contact"));
    }

    @Test
    void trustedContactMustExist() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.updateTrustedContact(
                user, new Dtos.TrustedContactRequest("testrahi1", "ghost")));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void updateSecurityRequiresCurrentPassword() {
        ApiException ex = assertThrows(ApiException.class, () -> service.updateSecurity(user,
                new Dtos.SecurityUpdateRequest("wrongpass",
                        "What is your favourite colour?", "blue")));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void updateSecurityChangesQuestionAndAnswer() {
        service.updateSecurity(user, new Dtos.SecurityUpdateRequest("testrahi1",
                "What is your favourite colour?", " Blue "));

        assertEquals("What is your favourite colour?", user.getSecurityQuestion());
        assertTrue(encoder.matches("blue", user.getSecurityAnswerHash()));
    }

    @Test
    void fullAnswerPathOldPasswordFailsNewPasswordWorks() {
        when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));
        Dtos.ForgotVerifyResponse verify = service.verifyForgot(
                new Dtos.ForgotVerifyRequest("rahi", null, "testuniversity"));
        PasswordResetToken token = tokenFor(verify.resetToken(),
                LocalDateTime.now().plusMinutes(5), false);
        when(tokenRepository.findByTokenHash(SecurityUtil.sha256Hex(verify.resetToken())))
                .thenReturn(Optional.of(token));

        service.resetPassword(new Dtos.ForgotResetRequest(
                verify.resetToken(), "brandnew1", "brandnew1"));

        assertFalse(encoder.matches("testrahi1", user.getPasswordHash()));
        assertTrue(encoder.matches("brandnew1", user.getPasswordHash()));
    }
}
