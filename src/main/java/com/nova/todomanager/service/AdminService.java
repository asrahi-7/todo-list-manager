package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

import java.util.List;

/**
 * Admin-only user management and system statistics.
 * Includes the registration approval flow: self-registered accounts
 * arrive as PENDING; approve() moves them to ACTIVE, reject() to
 * REJECTED. Accounts an admin creates directly start ACTIVE.
 *
 * An admin can NEVER set or learn a user's password - that power
 * was removed so an admin cannot impersonate a user. The only
 * reset-related admin powers are unlocking the forgot-try limit
 * and approving/cancelling supervised lost-both resets
 * (ResetRequestService), where the user sets their own password.
 */
public interface AdminService {

    List<Dtos.AdminUserResponse> listUsers();

    /** The approval queue: accounts waiting for an admin decision. */
    List<Dtos.AdminUserResponse> listPending();

    Dtos.UserResponse createUser(AppUser admin, Dtos.CreateUserRequest request);

    /** PENDING -> ACTIVE (the user can now log in). */
    Dtos.UserResponse approve(AppUser admin, Long userId);

    /** PENDING -> REJECTED (the user can never log in unless deleted/recreated). */
    Dtos.UserResponse reject(AppUser admin, Long userId);

    /** ACTIVE <-> DISABLED switch for already-approved accounts. */
    Dtos.UserResponse setEnabled(AppUser admin, Long userId, boolean enabled);

    /**
     * Promote to ADMIN or demote to USER. Multiple admins are allowed;
     * guards: an admin cannot demote themselves, and the system must
     * always keep at least one admin.
     */
    Dtos.UserResponse setRole(AppUser admin, Long userId, com.nova.todomanager.model.Role role);

    /**
     * Clear a user's forgot-password try-limit after too many wrong
     * attempts. This never touches the password itself.
     */
    void unlockResetAttempts(AppUser admin, Long userId);

    void deleteUser(AppUser admin, Long userId);

    Dtos.AdminStatsResponse stats();

    /** Recent activity of all users (admin audit view). */
    List<Dtos.ActivityResponse> recentActivity(int limit);
}
