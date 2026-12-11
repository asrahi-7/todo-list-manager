package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.ForbiddenException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.ResetRequest;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.ResetRequestRepository;
import com.nova.todomanager.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the lost-both reset: two approvals from two
 * different people, a safety delay during which the old password
 * keeps working and the user can cancel, then a one-time
 * completion code. Completing deletes the old encrypted notes
 * (the encryption code is lost and can never be reset).
 */
@ExtendWith(MockitoExtension.class)
class ResetRequestServiceImplTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private ResetRequestRepository resetRequestRepository;
    @Mock
    private NoteRepository noteRepository;
    @Mock
    private ActivityService activityService;
    @Mock
    private AuthService authService;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private ResetDelayGuard guard;
    private ResetRequestServiceImpl service;       // 24h delay
    private ResetRequestServiceImpl fastService;   // 0h delay (tests)

    private AppUser user;
    private AppUser contact;
    private AppUser admin;
    private AppUser stranger;

    /** The "database": the latest saved request. */
    private final AtomicReference<ResetRequest> latest = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        guard = new ResetDelayGuard(resetRequestRepository);
        service = new ResetRequestServiceImpl(userRepository, resetRequestRepository,
                noteRepository, encoder, activityService, authService, guard, 24);
        fastService = new ResetRequestServiceImpl(userRepository, resetRequestRepository,
                noteRepository, encoder, activityService, authService, guard, 0);

        user = new AppUser("rahi", encoder.encode("testrahi1"), "Rahi",
                "rahi@example.com", Role.USER, AccountStatus.ACTIVE);
        setId(user, 7L);
        user.setSecurityQuestion("What is your university name?");
        user.setSecurityAnswerHash(encoder.encode("testuniversity"));
        user.setRecoveryCodeHash(encoder.encode("33334444"));
        user.setTrustedContactId(8L);
        user.setNotesKeySalt("c2FsdA==");
        user.setWrappedDekPassword("aXY=.Y3Q=");
        user.setWrappedDekRecovery("aXY=.Y3Q=");

        contact = new AppUser("mim", encoder.encode("mim12345"), "Mim",
                "mim@example.com", Role.USER, AccountStatus.ACTIVE);
        setId(contact, 8L);

        admin = new AppUser("admin", encoder.encode("testadmin1"), "Administrator",
                "a@example.com", Role.ADMIN, AccountStatus.ACTIVE);
        setId(admin, 1L);

        stranger = new AppUser("stranger", "hash", "Stranger", "s@example.com",
                Role.USER, AccountStatus.ACTIVE);
        setId(stranger, 9L);

        lenient().when(resetRequestRepository.save(any())).thenAnswer(inv -> {
            ResetRequest r = inv.getArgument(0);
            if (r.getId() == null) {
                setId(r, 100L);
            }
            latest.set(r);
            return r;
        });
        lenient().when(resetRequestRepository.findFirstByUserIdOrderByIdDesc(anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(latest.get()));
        lenient().when(resetRequestRepository.findById(100L))
                .thenAnswer(inv -> Optional.ofNullable(latest.get()));
        lenient().when(userRepository.findByUsername("rahi")).thenReturn(Optional.of(user));
        lenient().when(userRepository.findById(8L)).thenReturn(Optional.of(contact));
        lenient().when(userRepository.findById(1L)).thenReturn(Optional.of(admin));
        lenient().when(noteRepository.countByOwnerIdAndEncryptedTrue(7L)).thenReturn(2L);
    }

    private static void setId(Object entity, long id) {
        try {
            java.lang.reflect.Field f =
                    com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private Long createAndApprove(ResetRequestServiceImpl svc) {
        svc.createRequest("rahi");
        svc.adminApprove(admin, 100L, false);
        svc.contactApprove(contact, 100L, false);
        return 100L;
    }

    /* ---------- Creation ---------- */

    @Test
    void createStartsPendingApprovals() {
        Dtos.ResetRequestStatusResponse st = service.createRequest("rahi");

        assertEquals("PENDING_APPROVALS", st.status());
        assertEquals("mim", st.trustedContactUsername());
        assertEquals(2, st.encryptedNotes());
    }

    @Test
    void secondCreateReturnsTheExistingRequest() {
        service.createRequest("rahi");
        Dtos.ResetRequestStatusResponse st = service.createRequest("rahi");
        assertTrue(st.message().contains("already in progress"));
    }

    @Test
    void createIsRateLimited() {
        when(resetRequestRepository.countByUserIdAndCreatedAtAfter(anyLong(), any()))
                .thenReturn(3L);
        ApiException ex = assertThrows(ApiException.class, () -> service.createRequest("rahi"));
        assertEquals(429, ex.getStatus().value());
    }

    /* ---------- Approvals ---------- */

    @Test
    void bothApprovalsStartTheDelay() {
        createAndApprove(service);

        Dtos.ResetRequestStatusResponse st = service.status("rahi");
        assertEquals("DELAY", st.status());
        assertTrue(st.adminApproved());
        assertTrue(st.contactApproved());
        assertNotNull(st.delayEndsAt());
    }

    @Test
    void oldPasswordWorksDuringDelayAndCancelRestoresNormal() {
        createAndApprove(service);

        // During the delay the login gate lets the old password in.
        guard.assertLoginAllowed(user);

        Dtos.ResetRequestStatusResponse st = service.cancelByAuthenticated(user);
        assertEquals("CANCELLED", st.status());
        // Still fine afterwards, and the request is no longer active.
        guard.assertLoginAllowed(user);
        assertFalse(guard.isReady(user));
    }

    @Test
    void cancelByProofWorksWithAnswerAndCode() {
        createAndApprove(service);
        Dtos.ResetRequestStatusResponse st = service.cancelByProof(
                new Dtos.ResetCancelRequest("rahi", null, "testuniversity"));
        assertEquals("CANCELLED", st.status());

        createAndApprove(service);
        st = service.cancelByProof(new Dtos.ResetCancelRequest("rahi", "33334444", null));
        assertEquals("CANCELLED", st.status());
    }

    @Test
    void cancelByWrongProofIsRejected() {
        service.createRequest("rahi");
        ApiException ex = assertThrows(ApiException.class, () -> service.cancelByProof(
                new Dtos.ResetCancelRequest("rahi", "00000000", "wrong")));
        assertEquals(400, ex.getStatus().value());
    }

    @Test
    void selfApprovalIsBlocked() {
        // The requester is an admin: they cannot approve themselves.
        user.setRole(Role.ADMIN);
        service.createRequest("rahi");
        ApiException ex = assertThrows(ApiException.class,
                () -> service.adminApprove(user, 100L, false));
        assertTrue(ex.getMessage().contains("your own"));
    }

    @Test
    void wrongContactCannotApprove() {
        service.createRequest("rahi");
        assertThrows(ForbiddenException.class,
                () -> service.contactApprove(stranger, 100L, false));
    }

    @Test
    void twoApprovalsMustComeFromTwoDifferentPeople() {
        // The trusted contact is the admin themselves.
        user.setTrustedContactId(1L);
        service.createRequest("rahi");
        service.adminApprove(admin, 100L, false);

        ApiException ex = assertThrows(ApiException.class,
                () -> service.contactApprove(admin, 100L, false));
        assertTrue(ex.getMessage().contains("two different people"));
    }

    @Test
    void noContactNeedsInPersonVerification() {
        user.setTrustedContactId(null);
        service.createRequest("rahi");

        ApiException ex = assertThrows(ApiException.class,
                () -> service.adminApprove(admin, 100L, false));
        assertTrue(ex.getMessage().contains("in person"));

        service.adminApprove(admin, 100L, true);
        assertEquals("DELAY", service.status("rahi").status());
        assertTrue(service.status("rahi").inPersonVerified());
    }

    @Test
    void soleAdminNeedsContactPlusInPerson() {
        user.setRole(Role.ADMIN);
        when(userRepository.countByRole(Role.ADMIN)).thenReturn(1L);
        service.createRequest("rahi");

        ApiException ex = assertThrows(ApiException.class,
                () -> service.contactApprove(contact, 100L, false));
        assertTrue(ex.getMessage().contains("in-person"));

        service.contactApprove(contact, 100L, true);
        assertEquals("DELAY", service.status("rahi").status());
    }

    @Test
    void adminCanCancelDuringDelay() {
        createAndApprove(service);
        Dtos.ResetRequestResponse r = service.adminCancel(admin, 100L);
        assertEquals("CANCELLED", r.status());
        assertEquals("ADMIN", r.cancelledBy());
    }

    /* ---------- Ready + completion ---------- */

    @Test
    void afterDelayOldPasswordStopsAndCodeCompletes() {
        createAndApprove(fastService);

        // Delay over: the old password no longer logs in.
        assertThrows(ForbiddenException.class, () -> guard.assertLoginAllowed(user));
        assertEquals("READY", fastService.status("rahi").status());

        Dtos.ResetCodeRevealResponse reveal = fastService.revealCode(admin, 100L);
        assertTrue(reveal.completionCode().matches("\\d{8}"));

        Dtos.ResetCompleteResponse done = fastService.complete(new Dtos.ResetCompleteRequest(
                "rahi", reveal.completionCode(), "What is your favourite colour?", "Blue",
                "newpass99", "newpass99"));

        // New credentials work; old ones do not.
        assertTrue(encoder.matches("newpass99", user.getPasswordHash()));
        assertFalse(encoder.matches("testrahi1", user.getPasswordHash()));
        assertTrue(encoder.matches(done.recoveryCode(), user.getRecoveryCodeHash()));
        assertFalse(encoder.matches("33334444", user.getRecoveryCodeHash()));
        // Old encrypted notes deleted; fresh start.
        assertEquals(2, done.deletedNotes());
        verify(noteRepository).deleteByOwnerIdAndEncryptedTrue(7L);
        assertFalse(user.hasNotesKeys());
        assertNotNull(done.keySetupToken());
        assertNotNull(user.getResetNoticeAt());
        verify(authService).invalidateSessions(7L);
        // Login gate is open again (request completed).
        guard.assertLoginAllowed(user);
    }

    @Test
    void completionCodeIsSingleUse() {
        createAndApprove(fastService);
        String code = fastService.revealCode(admin, 100L).completionCode();
        fastService.complete(new Dtos.ResetCompleteRequest(
                "rahi", code, "What is your favourite colour?", "Blue",
                "newpass99", "newpass99"));

        ApiException ex = assertThrows(ApiException.class, () -> fastService.complete(
                new Dtos.ResetCompleteRequest("rahi", code,
                        "What is your favourite colour?", "Blue", "another99", "another99")));
        assertTrue(ex.getMessage().contains("No password reset"));
    }

    @Test
    void wrongCompletionCodeIsRejected() {
        createAndApprove(fastService);
        fastService.revealCode(admin, 100L);

        ApiException ex = assertThrows(ApiException.class, () -> fastService.complete(
                new Dtos.ResetCompleteRequest("rahi", "00000000",
                        "What is your favourite colour?", "Blue", "newpass99", "newpass99")));
        assertTrue(ex.getMessage().contains("wrong or has expired"));
    }

    @Test
    void revealGuards() {
        createAndApprove(service); // still in DELAY (24h)
        ApiException ex = assertThrows(ApiException.class,
                () -> service.revealCode(admin, 100L));
        assertTrue(ex.getMessage().contains("not available yet"));

        service.cancelByAuthenticated(user);
        createAndApprove(fastService);
        assertThrows(ForbiddenException.class, () -> fastService.revealCode(stranger, 100L));
        ApiException self = assertThrows(ApiException.class,
                () -> fastService.revealCode(user, 100L));
        assertTrue(self.getMessage().contains("your own completion code"));
    }

    @Test
    void completeBeforeReadyIsRejected() {
        createAndApprove(service); // DELAY, not READY
        ApiException ex = assertThrows(ApiException.class, () -> service.complete(
                new Dtos.ResetCompleteRequest("rahi", "99998888",
                        "What is your favourite colour?", "Blue", "newpass99", "newpass99")));
        assertTrue(ex.getMessage().contains("not ready yet"));
    }

    @Test
    void cancelledRequestCodeNeverUsable() {
        createAndApprove(fastService);
        String code = fastService.revealCode(admin, 100L).completionCode();
        fastService.cancelByAuthenticated(user);

        ApiException ex = assertThrows(ApiException.class, () -> fastService.complete(
                new Dtos.ResetCompleteRequest("rahi", code,
                        "What is your favourite colour?", "Blue", "newpass99", "newpass99")));
        assertTrue(ex.getMessage().contains("No password reset"));
        assertTrue(encoder.matches("testrahi1", user.getPasswordHash()));
    }
}
