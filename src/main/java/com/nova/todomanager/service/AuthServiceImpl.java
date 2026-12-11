package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.ForbiddenException;
import com.nova.todomanager.exception.UnauthorizedException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registration + login rules:
 *  - register(): creates a PENDING account (admin approval required),
 *    with the security question, the one-time recovery (encryption)
 *    code, an optional trusted contact, and the browser-wrapped
 *    notes keys.
 *  - login(): 1) find the user, 2) check the BCrypt password hash,
 *    3) check the account status (only ACTIVE may enter; PENDING /
 *    REJECTED / DISABLED get a clear message), 4) check the
 *    lost-both reset delay (the old password works during the
 *    delay; once the delay ends it stops working), 5) issue a token.
 * The browser sends the token back in the "Authorization: Bearer ..."
 * header. Collections in use: a Map stores the active sessions.
 */
@Service
public class AuthServiceImpl implements AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivityService activityService;
    private final ResetDelayGuard delayGuard;
    private final PasswordResetService passwordResetService;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();

    public AuthServiceImpl(UserRepository userRepository, PasswordEncoder passwordEncoder,
                           ActivityService activityService, ResetDelayGuard delayGuard,
                           @org.springframework.context.annotation.Lazy
                           PasswordResetService passwordResetService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.activityService = activityService;
        this.delayGuard = delayGuard;
        this.passwordResetService = passwordResetService;
    }

    @Override
    @Transactional
    public Dtos.RegisterResponse register(Dtos.RegisterRequest request) {
        if (!request.password().equals(request.confirmPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Passwords do not match");
        }
        if (userRepository.existsByUsername(request.username().trim())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }
        String email = request.email() == null ? null : request.email().trim().toLowerCase();
        if (email != null && userRepository.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "Email already registered");
        }
        AppUser user = new AppUser(request.username().trim(),
                passwordEncoder.encode(request.password()),
                request.fullName().trim(), email, Role.USER, AccountStatus.PENDING);
        // Password recovery setup: store the question as text and only
        // BCrypt hashes of the answer and the generated 8-digit code.
        user.setSecurityQuestion(request.securityQuestion().trim());
        user.setSecurityAnswerHash(passwordEncoder.encode(
                SecurityUtil.normalizeAnswer(request.securityAnswer())));
        String recoveryCode = SecurityUtil.generateRecoveryCode(secureRandom);
        user.setRecoveryCodeHash(passwordEncoder.encode(recoveryCode));
        // Optional trusted contact for a future lost-both reset.
        if (request.trustedContactUsername() != null
                && !request.trustedContactUsername().isBlank()) {
            if (request.trustedContactUsername().trim().equals(request.username().trim())) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "You cannot be your own trusted contact - choose another person.");
            }
            user.setTrustedContactId(passwordResetService.resolveTrustedContactId(
                    request.trustedContactUsername(), null));
        }
        // Notes encryption: the browser generated the data key and
        // wrapped it with the password. The recovery-code wrap
        // follows via the one-time keySetupToken (the code only
        // exists after this call returns it).
        String keySetupToken = null;
        boolean hasSalt = request.notesKeySalt() != null && !request.notesKeySalt().isBlank();
        boolean hasWrap = request.wrappedDekPassword() != null
                && !request.wrappedDekPassword().isBlank();
        if (hasSalt != hasWrap) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Notes-encryption setup is incomplete (salt and wrapped key must come together).");
        }
        if (hasSalt) {
            user.setNotesKeySalt(request.notesKeySalt());
            user.setWrappedDekPassword(request.wrappedDekPassword());
            keySetupToken = UUID.randomUUID().toString();
            user.setKeySetupTokenHash(SecurityUtil.sha256Hex(keySetupToken));
        }
        AppUser saved = userRepository.save(user);
        activityService.log(saved, ActivityAction.REGISTERED,
                "Registered a new account (waiting for admin approval)");
        return new Dtos.RegisterResponse(
                "Account created. Your account is waiting for admin approval - "
                        + "you can log in after an admin approves it. "
                        + "Save your 8-digit recovery code now: it is shown only once "
                        + "and can never be reset or recovered. If you forget your "
                        + "password and this code, your encrypted notes will be deleted.",
                userResponse(saved), recoveryCode, keySetupToken);
    }

    @Override
    public Dtos.LoginResponse login(String username, String password) {
        AppUser user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UnauthorizedException("Invalid username or password"));
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid username or password");
        }
        // Password is correct - now the account state decides.
        if (!user.canLogin()) {
            throw new ForbiddenException(user.getStatus().loginBlockMessage());
        }
        // Lost-both reset delay: the old password keeps working
        // during the delay (the login response carries the banner
        // data); once the delay ends, only the completion code works.
        delayGuard.assertLoginAllowed(user);
        String token = UUID.randomUUID().toString();
        sessions.put(token, user.getId());
        activityService.log(user, ActivityAction.LOGGED_IN, "Logged in");
        return new Dtos.LoginResponse(token, userResponse(user));
    }

    @Override
    public AppUser requireUser(String authorizationHeader) {
        Long userId = userIdFromHeader(authorizationHeader);
        AppUser user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("Session expired, please log in again"));
        if (!user.canLogin()) {
            throw new ForbiddenException(user.getStatus().loginBlockMessage());
        }
        delayGuard.assertLoginAllowed(user);
        return user;
    }

    @Override
    public Dtos.UserResponse userResponse(AppUser user) {
        String contactName = user.getTrustedContactId() == null ? null
                : userRepository.findById(user.getTrustedContactId())
                .map(AppUser::getUsername).orElse(null);
        return Dtos.UserResponse.from(user, contactName, delayGuard.delayEndsAt(user));
    }

    @Override
    public AppUser requireAdmin(String authorizationHeader) {
        AppUser user = requireUser(authorizationHeader);
        if (!user.isAdmin()) {
            throw new ForbiddenException("Admin access only");
        }
        return user;
    }

    @Override
    @Transactional
    public void changePassword(AppUser user, String currentPassword, String newPassword) {
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Current password is wrong");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        // The password wrap of the notes key is now stale; the
        // browser rewraps it with the new password right after
        // this call (the recovery-code wrap never changes). Until
        // the rewrap lands, the notes count as locked.
        if (user.hasNotesKeys()) {
            user.setNotesLocked(true);
        }
        userRepository.save(user);
        activityService.log(user, ActivityAction.PASSWORD_CHANGED, "Changed the account password");
    }

    @Override
    @Transactional
    public void dismissResetNotice(AppUser user) {
        if (user.getResetNoticeAt() != null) {
            user.setResetNoticeAt(null);
            userRepository.save(user);
            activityService.log(user, ActivityAction.RESET_NOTICE_DISMISSED,
                    "Dismissed the lost-both reset banner");
        }
    }

    @Override
    @Transactional
    public Dtos.UserResponse updateProfile(AppUser user, Dtos.UpdateProfileRequest request) {
        String email = request.email() == null || request.email().isBlank()
                ? null : request.email().trim().toLowerCase();
        if (email != null) {
            userRepository.findByEmail(email)
                    .filter(other -> !other.getId().equals(user.getId()))
                    .ifPresent(other -> {
                        throw new ApiException(HttpStatus.CONFLICT, "Email already registered");
                    });
        }
        // Optional username change. Sessions store the user id (not the
        // username), so the user stays logged in after renaming.
        String oldUsername = user.getUsername();
        String newUsername = request.username() == null ? null : request.username().trim();
        boolean usernameChanged = newUsername != null && !newUsername.isBlank()
                && !newUsername.equals(oldUsername);
        if (usernameChanged) {
            userRepository.findByUsername(newUsername)
                    .filter(other -> !other.getId().equals(user.getId()))
                    .ifPresent(other -> {
                        throw new ApiException(HttpStatus.CONFLICT,
                                "That username is already taken - please choose another");
                    });
            user.setUsername(newUsername);
        }
        // Partial update: blank fields keep their current values.
        if (request.fullName() != null && !request.fullName().isBlank()) {
            user.setFullName(request.fullName().trim());
        }
        if (email != null) {
            user.setEmail(email);
        }
        AppUser saved = userRepository.save(user);
        activityService.log(saved, ActivityAction.PROFILE_UPDATED, "Updated profile (name/email)");
        if (usernameChanged) {
            activityService.log(saved, ActivityAction.USERNAME_CHANGED,
                    "Changed username from '" + oldUsername + "' to '" + newUsername + "'");
        }
        return userResponse(saved);
    }

    @Override
    public void logout(String authorizationHeader) {
        String token = tokenFromHeader(authorizationHeader);
        if (token != null) {
            sessions.remove(token);
        }
    }

    @Override
    public void invalidateSessions(Long userId) {
        sessions.values().removeIf(id -> id.equals(userId));
    }

    private Long userIdFromHeader(String header) {
        String token = tokenFromHeader(header);
        if (token == null || !sessions.containsKey(token)) {
            throw new UnauthorizedException("Please log in first");
        }
        return sessions.get(token);
    }

    private String tokenFromHeader(String header) {
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        return header.substring("Bearer ".length()).trim();
    }
}
