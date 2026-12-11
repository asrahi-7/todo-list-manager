package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.AdminService;
import com.nova.todomanager.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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

/**
 * Every endpoint here first calls requireAdmin - normal users get
 * HTTP 403. There is deliberately no "set/reset a user's password"
 * endpoint: admins can never set or learn passwords. Their only
 * reset-related powers are unlocking the forgot-try limit and
 * approving/cancelling supervised lost-both resets, where the
 * user sets their own password after a safety delay.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AuthService authService;
    private final AdminService adminService;
    private final com.nova.todomanager.service.ResetRequestService resetRequestService;

    public AdminController(AuthService authService, AdminService adminService,
                           com.nova.todomanager.service.ResetRequestService resetRequestService) {
        this.authService = authService;
        this.adminService = adminService;
        this.resetRequestService = resetRequestService;
    }

    @GetMapping("/users")
    public List<Dtos.AdminUserResponse> listUsers(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        authService.requireAdmin(auth);
        return adminService.listUsers();
    }

    /** Approval queue: self-registered accounts waiting for a decision. */
    @GetMapping("/pending")
    public List<Dtos.AdminUserResponse> listPending(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        authService.requireAdmin(auth);
        return adminService.listPending();
    }

    @PostMapping("/users")
    public ResponseEntity<Dtos.UserResponse> createUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.CreateUserRequest request) {
        AppUser admin = authService.requireAdmin(auth);
        return ResponseEntity.status(HttpStatus.CREATED).body(adminService.createUser(admin, request));
    }

    @PostMapping("/users/{id}/approve")
    public Dtos.UserResponse approve(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser admin = authService.requireAdmin(auth);
        return adminService.approve(admin, id);
    }

    @PostMapping("/users/{id}/reject")
    public Dtos.UserResponse reject(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser admin = authService.requireAdmin(auth);
        return adminService.reject(admin, id);
    }

    @PutMapping("/users/{id}/enabled")
    public Dtos.UserResponse setEnabled(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @RequestBody Dtos.SetEnabledRequest request) {
        AppUser admin = authService.requireAdmin(auth);
        return adminService.setEnabled(admin, id, request.enabled());
    }

    /** Promote to ADMIN / demote to USER (multiple admins allowed). */
    @PutMapping("/users/{id}/role")
    public Dtos.UserResponse setRole(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @RequestBody Dtos.SetRoleRequest request) {
        AppUser admin = authService.requireAdmin(auth);
        return adminService.setRole(admin, id, request.role());
    }

    /**
     * Clear a user's forgot-password try-limit. This is the ONLY
     * password-adjacent help an admin can give directly - the
     * password itself is never set or seen by the admin.
     */
    @PostMapping("/users/{id}/unlock-reset")
    public ResponseEntity<Map<String, String>> unlockReset(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser admin = authService.requireAdmin(auth);
        adminService.unlockResetAttempts(admin, id);
        return ResponseEntity.ok(Map.of("message",
                "Password-reset tries unlocked - the user can try their recovery code / answer again"));
    }

    /* ---------- Lost-both reset requests ---------- */

    /** The reset-request queue (all requests, newest first). */
    @GetMapping("/reset-requests")
    public List<Dtos.ResetRequestResponse> resetRequests(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        authService.requireAdmin(auth);
        return resetRequestService.adminQueue();
    }

    @PostMapping("/reset-requests/{id}/approve")
    public Dtos.ResetRequestResponse approveResetRequest(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @RequestBody Dtos.ResetApproveRequest request) {
        AppUser admin = authService.requireAdmin(auth);
        return resetRequestService.adminApprove(admin, id,
                request != null && request.inPersonVerified());
    }

    @PostMapping("/reset-requests/{id}/cancel")
    public Dtos.ResetRequestResponse cancelResetRequest(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser admin = authService.requireAdmin(auth);
        return resetRequestService.adminCancel(admin, id);
    }

    /** Reveal the one-time completion code to hand to the user in person. */
    @PostMapping("/reset-requests/{id}/reveal-code")
    public Dtos.ResetCodeRevealResponse revealResetCode(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser admin = authService.requireAdmin(auth);
        return resetRequestService.revealCode(admin, id);
    }

    @DeleteMapping("/users/{id}")
    public ResponseEntity<Map<String, String>> deleteUser(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser admin = authService.requireAdmin(auth);
        adminService.deleteUser(admin, id);
        return ResponseEntity.ok(Map.of("message", "User deleted"));
    }

    @GetMapping("/stats")
    public Dtos.AdminStatsResponse stats(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        authService.requireAdmin(auth);
        return adminService.stats();
    }

    /** Recent activity across all users (audit view). */
    @GetMapping("/activity")
    public List<Dtos.ActivityResponse> activity(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(defaultValue = "30") int limit) {
        authService.requireAdmin(auth);
        return adminService.recentActivity(limit);
    }
}
