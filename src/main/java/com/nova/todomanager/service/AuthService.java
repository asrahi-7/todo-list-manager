package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

/**
 * Interface for authentication work. Controllers depend on this
 * interface, not on the concrete class (abstraction / polymorphism).
 */
public interface AuthService {

    /**
     * Public self-registration. The new account is created in
     * PENDING state and cannot log in until an admin approves it.
     * The response carries the one-time 8-digit recovery code.
     */
    Dtos.RegisterResponse register(Dtos.RegisterRequest request);

    Dtos.LoginResponse login(String username, String password);

    AppUser requireUser(String authorizationHeader);

    AppUser requireAdmin(String authorizationHeader);

    /** The user as the API shows them (trusted contact + reset banner data). */
    Dtos.UserResponse userResponse(AppUser user);

    void changePassword(AppUser user, String currentPassword, String newPassword);

    /** Dismiss the "your password was reset" banner after a lost-both reset. */
    void dismissResetNotice(AppUser user);

    Dtos.UserResponse updateProfile(AppUser user, Dtos.UpdateProfileRequest request);

    void logout(String authorizationHeader);

    /** Ends every session of one user (used after a password reset). */
    void invalidateSessions(Long userId);
}
