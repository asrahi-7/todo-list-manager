package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.AuthService;
import com.nova.todomanager.service.NotesKeyService;
import com.nova.todomanager.service.PasswordResetService;
import com.nova.todomanager.service.ResetRequestService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final NotesKeyService notesKeyService;
    private final ResetRequestService resetRequestService;

    public AuthController(AuthService authService, PasswordResetService passwordResetService,
                          NotesKeyService notesKeyService,
                          ResetRequestService resetRequestService) {
        this.authService = authService;
        this.passwordResetService = passwordResetService;
        this.notesKeyService = notesKeyService;
        this.resetRequestService = resetRequestService;
    }

    /**
     * Public self-registration. The account is created as PENDING;
     * an admin must approve it before the user can log in. The
     * response includes the one-time 8-digit recovery code.
     */
    @PostMapping("/register")
    public ResponseEntity<Dtos.RegisterResponse> register(@Valid @RequestBody Dtos.RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    /**
     * One-time public upload of the wrapped notes keys, right after
     * registration (the recovery-code wrap can only be computed
     * once the code exists) or after a lost-both completion.
     */
    @PostMapping("/register-keys")
    public ResponseEntity<Map<String, String>> registerKeys(
            @Valid @RequestBody Dtos.RegisterKeysRequest request) {
        notesKeyService.registerKeys(request);
        return ResponseEntity.ok(Map.of("message", "Notes encryption keys stored"));
    }

    /* ---------- Forgot password (security question + recovery code) ---------- */

    /** Step 1: username -> the account's security question. */
    @PostMapping("/forgot/start")
    public Dtos.ForgotStartResponse forgotStart(@Valid @RequestBody Dtos.ForgotStartRequest request) {
        return passwordResetService.startForgot(request.username());
    }

    /** Step 2: recovery code OR security answer -> single-use reset token. */
    @PostMapping("/forgot/verify")
    public Dtos.ForgotVerifyResponse forgotVerify(@Valid @RequestBody Dtos.ForgotVerifyRequest request) {
        return passwordResetService.verifyForgot(request);
    }

    /** Step 3: spend the token, set the new password. */
    @PostMapping("/forgot/reset")
    public ResponseEntity<Map<String, String>> forgotReset(@Valid @RequestBody Dtos.ForgotResetRequest request) {
        passwordResetService.resetPassword(request);
        return ResponseEntity.ok(Map.of("message",
                "Password reset successfully. Log in with your new password."));
    }

    /* ---------- Profile security settings ---------- */

    @GetMapping("/security")
    public Dtos.SecurityInfoResponse securityInfo(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return passwordResetService.securityInfo(user);
    }

    @PutMapping("/security")
    public ResponseEntity<Map<String, String>> updateSecurity(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.SecurityUpdateRequest request) {
        AppUser user = authService.requireUser(auth);
        passwordResetService.updateSecurity(user, request);
        return ResponseEntity.ok(Map.of("message", "Security question and answer updated"));
    }

    // There is deliberately NO regenerate-code endpoint: the
    // recovery (encryption) code is issued once and can never be
    // reset or re-issued by anyone.

    /** Choose/change the trusted contact for a future lost-both reset. */
    @PutMapping("/security/trusted-contact")
    public Dtos.SecurityInfoResponse updateTrustedContact(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.TrustedContactRequest request) {
        AppUser user = authService.requireUser(auth);
        return passwordResetService.updateTrustedContact(user, request);
    }

    /* ---------- Notes encryption keys (browser-wrapped blobs) ---------- */

    @GetMapping("/notes-keys")
    public Dtos.NotesKeysResponse notesKeys(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return notesKeyService.getKeys(user);
    }

    @PostMapping("/notes-keys/setup")
    public Dtos.NotesKeysResponse notesKeysSetup(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.NotesKeysSetupRequest request) {
        AppUser user = authService.requireUser(auth);
        return notesKeyService.setupKeys(user, request);
    }

    @PutMapping("/notes-keys/rewrap-password")
    public Dtos.NotesKeysResponse rewrapPassword(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.RewrapKeyRequest request) {
        AppUser user = authService.requireUser(auth);
        return notesKeyService.rewrapPassword(user, request);
    }

    @PutMapping("/notes-keys/rewrap-recovery")
    public Dtos.NotesKeysResponse rewrapRecovery(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.RewrapKeyRequest request) {
        AppUser user = authService.requireUser(auth);
        return notesKeyService.rewrapRecovery(user, request);
    }

    /* ---------- Lost-both reset (answer AND code lost) ---------- */

    /** Public: start a lost-both reset for a username. */
    @PostMapping("/reset-request")
    public Dtos.ResetRequestStatusResponse createResetRequest(
            @Valid @RequestBody Dtos.ResetRequestCreateRequest request) {
        return resetRequestService.createRequest(request.username());
    }

    /** Public: follow a lost-both reset without logging in. */
    @GetMapping("/reset-request/status")
    public Dtos.ResetRequestStatusResponse resetRequestStatus(
            @RequestParam String username) {
        return resetRequestService.status(username);
    }

    /** Public: cancel by proving the answer/code after all. */
    @PostMapping("/reset-request/cancel")
    public Dtos.ResetRequestStatusResponse cancelResetRequest(
            @Valid @RequestBody Dtos.ResetCancelRequest request) {
        return resetRequestService.cancelByProof(request);
    }

    /** Logged-in cancel from the delay banner (old password login). */
    @PostMapping("/reset-request/cancel-authenticated")
    public Dtos.ResetRequestStatusResponse cancelResetAuthenticated(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return resetRequestService.cancelByAuthenticated(user);
    }

    /** Public: spend the completion code, set new Q&A + password. */
    @PostMapping("/reset-request/complete")
    public Dtos.ResetCompleteResponse completeResetRequest(
            @Valid @RequestBody Dtos.ResetCompleteRequest request) {
        return resetRequestService.complete(request);
    }

    /** Requests this user is the trusted contact for. */
    @GetMapping("/reset-requests/contact-inbox")
    public List<Dtos.ResetRequestResponse> contactInbox(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return resetRequestService.contactInbox(user);
    }

    @PostMapping("/reset-requests/{id}/contact-approve")
    public Dtos.ResetRequestResponse contactApprove(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @RequestBody Dtos.ResetApproveRequest request) {
        AppUser user = authService.requireUser(auth);
        return resetRequestService.contactApprove(user, id,
                request != null && request.inPersonVerified());
    }

    /** Reveal the completion code (admin or trusted contact, READY only). */
    @PostMapping("/reset-requests/{id}/reveal-code")
    public Dtos.ResetCodeRevealResponse revealCode(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser user = authService.requireUser(auth);
        return resetRequestService.revealCode(user, id);
    }

    /** Dismiss the "your password was reset" banner. */
    @PostMapping("/reset-notice/dismiss")
    public ResponseEntity<Map<String, String>> dismissResetNotice(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        authService.dismissResetNotice(user);
        return ResponseEntity.ok(Map.of("message", "Banner dismissed"));
    }

    @PostMapping("/login")
    public Dtos.LoginResponse login(@Valid @RequestBody Dtos.LoginRequest request) {
        return authService.login(request.username(), request.password());
    }

    @GetMapping("/me")
    public Dtos.UserResponse me(@RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return authService.userResponse(user);
    }

    @PutMapping("/profile")
    public Dtos.UserResponse updateProfile(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.UpdateProfileRequest request) {
        AppUser user = authService.requireUser(auth);
        return authService.updateProfile(user, request);
    }

    @PostMapping("/change-password")
    public ResponseEntity<Map<String, String>> changePassword(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.ChangePasswordRequest request) {
        AppUser user = authService.requireUser(auth);
        authService.changePassword(user, request.currentPassword(), request.newPassword());
        return ResponseEntity.ok(Map.of("message", "Password changed"));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        authService.logout(auth);
        return ResponseEntity.ok(Map.of("message", "Logged out"));
    }
}
