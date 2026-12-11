package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.exception.NotFoundException;
import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.repository.ActivityRepository;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import com.nova.todomanager.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Admin business rules. Status transitions are guarded so an admin
 * cannot, for example, "approve" an account that is not pending, or
 * disable/delete their own admin account. Every admin action is
 * written to the activity log.
 */
@Service
public class AdminServiceImpl implements AdminService {

    private final UserRepository userRepository;
    private final TodoRepository todoRepository;
    private final NoteRepository noteRepository;
    private final TagRepository tagRepository;
    private final ActivityRepository activityRepository;
    private final com.nova.todomanager.repository.PasswordResetTokenRepository passwordResetTokenRepository;
    private final com.nova.todomanager.repository.ResetRequestRepository resetRequestRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivityService activityService;
    private final PasswordResetService passwordResetService;

    public AdminServiceImpl(UserRepository userRepository, TodoRepository todoRepository,
                            NoteRepository noteRepository, TagRepository tagRepository,
                            ActivityRepository activityRepository,
                            com.nova.todomanager.repository.PasswordResetTokenRepository passwordResetTokenRepository,
                            com.nova.todomanager.repository.ResetRequestRepository resetRequestRepository,
                            PasswordEncoder passwordEncoder, ActivityService activityService,
                            PasswordResetService passwordResetService) {
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.resetRequestRepository = resetRequestRepository;
        this.userRepository = userRepository;
        this.todoRepository = todoRepository;
        this.noteRepository = noteRepository;
        this.tagRepository = tagRepository;
        this.activityRepository = activityRepository;
        this.passwordEncoder = passwordEncoder;
        this.activityService = activityService;
        this.passwordResetService = passwordResetService;
    }

    @Override
    public List<Dtos.AdminUserResponse> listUsers() {
        return userRepository.findAll().stream().map(this::toAdminUser).toList();
    }

    @Override
    public List<Dtos.AdminUserResponse> listPending() {
        return userRepository.findByStatusOrderByIdAsc(AccountStatus.PENDING)
                .stream().map(this::toAdminUser).toList();
    }

    @Override
    @Transactional
    public Dtos.UserResponse createUser(AppUser admin, Dtos.CreateUserRequest request) {
        if (userRepository.existsByUsername(request.username().trim())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }
        String email = request.email() == null || request.email().isBlank()
                ? null : request.email().trim().toLowerCase();
        if (email != null && userRepository.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "Email already registered");
        }
        Role role = request.role() == null ? Role.USER : request.role();
        // Admin-created accounts skip the approval queue: ACTIVE at once.
        AppUser user = new AppUser(request.username().trim(),
                passwordEncoder.encode(request.password()),
                request.fullName(), email, role, AccountStatus.ACTIVE);
        AppUser saved = userRepository.save(user);
        activityService.log(admin, ActivityAction.USER_CREATED,
                "Created user '" + saved.getUsername() + "' (" + role + ")");
        return Dtos.UserResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.UserResponse approve(AppUser admin, Long userId) {
        AppUser target = findUser(userId);
        if (target.getStatus() != AccountStatus.PENDING) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Only pending accounts can be approved (current status: " + target.getStatus() + ")");
        }
        target.setStatus(AccountStatus.ACTIVE);
        AppUser saved = userRepository.save(target);
        activityService.log(admin, ActivityAction.USER_APPROVED,
                "Approved account '" + saved.getUsername() + "'");
        return Dtos.UserResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.UserResponse reject(AppUser admin, Long userId) {
        AppUser target = findUser(userId);
        if (target.getStatus() != AccountStatus.PENDING) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Only pending accounts can be rejected (current status: " + target.getStatus() + ")");
        }
        target.setStatus(AccountStatus.REJECTED);
        AppUser saved = userRepository.save(target);
        activityService.log(admin, ActivityAction.USER_REJECTED,
                "Rejected account '" + saved.getUsername() + "'");
        return Dtos.UserResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.UserResponse setEnabled(AppUser admin, Long userId, boolean enabled) {
        AppUser target = findUser(userId);
        if (java.util.Objects.equals(target.getId(), admin.getId()) && !enabled) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot disable your own admin account");
        }
        if (enabled) {
            if (target.getStatus() == AccountStatus.PENDING) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "This account is pending - use Approve instead of Enable");
            }
            if (target.getStatus() == AccountStatus.REJECTED) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "A rejected account cannot be enabled - delete it and let the user register again");
            }
            target.setStatus(AccountStatus.ACTIVE);
        } else {
            if (target.getStatus() != AccountStatus.ACTIVE) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Only active accounts can be disabled (current status: " + target.getStatus() + ")");
            }
            if (target.isAdmin() && userRepository.countByRole(Role.ADMIN) <= 1) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "At least one admin must remain - promote another user first");
            }
            target.setStatus(AccountStatus.DISABLED);
        }
        AppUser saved = userRepository.save(target);
        activityService.log(admin, enabled ? ActivityAction.USER_ENABLED : ActivityAction.USER_DISABLED,
                (enabled ? "Enabled" : "Disabled") + " account '" + saved.getUsername() + "'");
        return Dtos.UserResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.UserResponse setRole(AppUser admin, Long userId, Role role) {
        if (role == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Role is required (ADMIN or USER)");
        }
        AppUser target = findUser(userId);
        if (target.getRole() == role) {
            return Dtos.UserResponse.from(target); // nothing to change
        }
        if (role == Role.USER) {
            // Demoting an admin: never yourself, never the last admin.
            if (java.util.Objects.equals(target.getId(), admin.getId())) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "You cannot demote your own admin account");
            }
            if (userRepository.countByRole(Role.ADMIN) <= 1) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "At least one admin must remain - promote another user first");
            }
        }
        Role oldRole = target.getRole();
        target.setRole(role);
        AppUser saved = userRepository.save(target);
        activityService.log(admin, ActivityAction.ROLE_CHANGED,
                "Changed role of '" + saved.getUsername() + "' from " + oldRole + " to " + role);
        return Dtos.UserResponse.from(saved);
    }

    @Override
    @Transactional
    public void unlockResetAttempts(AppUser admin, Long userId) {
        AppUser target = findUser(userId);
        // Clears the in-memory try-limit and audit-logs it. The
        // password itself is never touched: admins cannot set or
        // learn passwords in this system.
        passwordResetService.unlockAttempts(admin, target.getUsername());
    }

    @Override
    @Transactional
    public void deleteUser(AppUser admin, Long userId) {
        AppUser target = findUser(userId);
        if (java.util.Objects.equals(target.getId(), admin.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot delete your own admin account");
        }
        if (target.isAdmin() && userRepository.countByRole(Role.ADMIN) <= 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "At least one admin must remain - promote another user first");
        }
        String username = target.getUsername();
        // Anyone who chose this user as trusted contact loses that
        // contact (their lost-both reset falls back to in-person).
        userRepository.findByTrustedContactId(userId).forEach(u -> {
            u.setTrustedContactId(null);
            userRepository.save(u);
        });
        // Remove the user's data first (tag links, tasks, notes, tags,
        // activity, reset tokens/requests), then the account itself -
        // foreign keys stay happy.
        todoRepository.unlinkTagsByOwnerId(userId);
        todoRepository.deleteByOwnerId(userId);
        noteRepository.deleteByOwnerId(userId);
        tagRepository.deleteByOwnerId(userId);
        activityRepository.deleteByActorId(userId);
        passwordResetTokenRepository.deleteByUserId(userId);
        resetRequestRepository.deleteByUserId(userId);
        userRepository.clearTrustedContact(userId);
        userRepository.delete(target);
        activityService.log(admin, ActivityAction.USER_DELETED,
                "Deleted account '" + username + "' and all its data");
    }

    @Override
    public Dtos.AdminStatsResponse stats() {
        List<AppUser> users = userRepository.findAll();
        long admins = users.stream().filter(AppUser::isAdmin).count();
        long active = users.stream().filter(u -> u.getStatus() == AccountStatus.ACTIVE).count();
        long pending = users.stream().filter(u -> u.getStatus() == AccountStatus.PENDING).count();
        long rejected = users.stream().filter(u -> u.getStatus() == AccountStatus.REJECTED).count();
        long disabled = users.stream().filter(u -> u.getStatus() == AccountStatus.DISABLED).count();
        long totalTodos = todoRepository.count();
        long completedTodos = todoRepository.findAll().stream()
                .filter(t -> t.getStatus() == TaskStatus.COMPLETED).count();
        int percent = totalTodos == 0 ? 0 : (int) Math.round(completedTodos * 100.0 / totalTodos);
        return new Dtos.AdminStatsResponse(users.size(), admins, active, pending, rejected,
                disabled, totalTodos, completedTodos, percent, noteRepository.count());
    }

    @Override
    public List<Dtos.ActivityResponse> recentActivity(int limit) {
        return activityService.recentAll(limit);
    }

    private AppUser findUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private Dtos.AdminUserResponse toAdminUser(AppUser u) {
        return new Dtos.AdminUserResponse(
                u.getId(), u.getUsername(), u.getFullName(), u.getEmail(), u.getRole(), u.getStatus(),
                todoRepository.countByOwnerId(u.getId()),
                noteRepository.countByOwnerId(u.getId()),
                u.getCreatedAt());
    }
}
