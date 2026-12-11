package com.nova.todomanager.dto;

import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.ActivityLog;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Note;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Recurrence;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.model.Tag;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * Data Transfer Objects: what the API receives and sends as JSON.
 * Records keep them short; validation annotations guard the input.
 * Entities are never sent directly - a DTO controls exactly which
 * fields leave the server (for example, the password hash never does).
 */
public final class Dtos {

    private Dtos() {
    }

    /* ---------------- Auth / account ---------------- */

    public record LoginRequest(
            @NotBlank String username,
            @NotBlank String password) {
    }

    public record LoginResponse(String token, UserResponse user) {
    }

    /**
     * Public self-registration. The account is created as PENDING.
     * The security question + answer are required: together with the
     * generated 8-digit recovery code they are how the user resets a
     * forgotten password later (no email codes in this system).
     */
    public record RegisterRequest(
            @NotBlank @Size(min = 3, max = 50) String username,
            @NotBlank @Size(max = 100) String fullName,
            @NotBlank @Email @Size(max = 150) String email,
            @NotBlank @Size(min = 6, max = 100) String password,
            @NotBlank String confirmPassword,
            @NotBlank @Size(min = 5, max = 200) String securityQuestion,
            @NotBlank @Size(min = 2, max = 200) String securityAnswer,
            /** Optional: username of an existing user who can approve a lost-both reset. */
            @Size(max = 50) String trustedContactUsername,
            /** Notes encryption: browser-generated salt + password-wrapped data key. */
            @Size(max = 100) String notesKeySalt,
            @Size(max = 500) String wrappedDekPassword) {
    }

    /**
     * Registration result. The plain 8-digit recovery (encryption)
     * code is returned exactly once, here; only its BCrypt hash is
     * stored, so it can never be shown, reset or regenerated again -
     * it wraps the notes key for the life of that key. The
     * keySetupToken lets the browser upload the wrapped notes keys
     * once, right away, before the account is approved.
     */
    public record RegisterResponse(String message, UserResponse user, String recoveryCode,
                                   String keySetupToken) {
    }

    /**
     * One-time upload of the wrapped notes keys (after registration,
     * or after a lost-both reset issues a fresh code). The token is
     * single-use; all three blobs are stored as-is (the server cannot
     * unwrap any of them).
     */
    public record RegisterKeysRequest(
            @NotBlank String keySetupToken,
            @NotBlank @Size(max = 100) String salt,
            @NotBlank @Size(max = 500) String wrappedDekPassword,
            @NotBlank @Size(max = 500) String wrappedDekRecovery) {
    }

    /* ---------------- Notes encryption keys (zero-knowledge) ---------------- */

    /**
     * The wrapped notes keys the server stores. Wrapping happens in
     * the browser; these blobs are useless without the password or
     * the recovery code, so the server can never read the notes.
     */
    public record NotesKeysResponse(String salt, String wrappedDekPassword,
                                    String wrappedDekRecovery, boolean hasKeys,
                                    boolean notesLocked, int currentKeyVersion) {
    }

    /** First-time key setup (accounts created before encryption shipped). */
    public record NotesKeysSetupRequest(
            @NotBlank @Size(max = 100) String salt,
            @NotBlank @Size(max = 500) String wrappedDekPassword,
            @Size(max = 500) String wrappedDekRecovery) {
    }

    /** Re-wrap the data key (password change, or unlock with the recovery code). */
    public record RewrapKeyRequest(
            @NotBlank @Size(max = 500) String wrappedKey) {
    }

    /* ---------------- Forgot password (security question + code) ---------------- */

    public record ForgotStartRequest(
            @NotBlank String username) {
    }

    /** The user's own security question, shown at forgot-password step 2. */
    public record ForgotStartResponse(String username, String securityQuestion) {
    }

    /**
     * Prove identity with EITHER the 8-digit recovery code OR the
     * answer to the security question (one of the two is enough).
     */
    public record ForgotVerifyRequest(
            @NotBlank String username,
            @Size(max = 20) String code,
            @Size(max = 200) String answer) {
    }

    /**
     * Single-use reset token, valid for a few minutes. proofType is
     * "CODE" or "ANSWER": after a CODE reset the browser can rewrap
     * the notes key at once; after an ANSWER reset the notes stay
     * locked until the recovery code is entered.
     */
    public record ForgotVerifyResponse(String resetToken, int expiresInMinutes, String proofType) {
    }

    public record ForgotResetRequest(
            @NotBlank String resetToken,
            @NotBlank @Size(min = 6, max = 100) String newPassword,
            @NotBlank String confirmPassword) {
    }

    /** What the Profile security section shows (never the hashes). */
    public record SecurityInfoResponse(String securityQuestion, boolean hasRecoveryCode,
                                       String trustedContactUsername,
                                       /** True when wrapped notes keys exist. */
                                       boolean notesKeysReady,
                                       /** True when the recovery-code wrap exists. */
                                       boolean notesRecoveryReady) {
    }

    /** Choose/change the trusted contact (current password required). */
    public record TrustedContactRequest(
            @NotBlank String currentPassword,
            @Size(max = 50) String trustedContactUsername) {
    }

    /** Change security question/answer (current password required). */
    public record SecurityUpdateRequest(
            @NotBlank String currentPassword,
            @NotBlank @Size(min = 5, max = 200) String securityQuestion,
            @NotBlank @Size(min = 2, max = 200) String securityAnswer) {
    }

    // NOTE: there is deliberately no "regenerate recovery code"
    // request/response. The recovery (encryption) code is issued
    // once and can never be reset: it wraps the notes key, and
    // nobody - not the admin, not the system - can re-issue it.

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Size(min = 6, max = 100) String newPassword) {
    }

    /**
     * Profile edit. Username is optional: null/blank keeps the current
     * one; a new value must be unique (409 if taken). The session token
     * is tied to the user id, so renaming never logs the user out.
     */
    public record UpdateProfileRequest(
            @Size(max = 100) String fullName,
            @Email @Size(max = 150) String email,
            @Size(min = 3, max = 50) String username) {
    }

    public record UserResponse(Long id, String username, String fullName, String email,
                               Role role, AccountStatus status, LocalDateTime createdAt,
                               String trustedContactUsername, boolean notesLocked,
                               /** Non-null while a lost-both reset delay is running. */
                               LocalDateTime resetDelayEndsAt,
                               /** Non-null after a lost-both reset until the banner is dismissed. */
                               LocalDateTime resetNoticeAt) {
        public static UserResponse from(AppUser u) {
            return from(u, null, null);
        }

        public static UserResponse from(AppUser u, String trustedContactUsername,
                                        LocalDateTime resetDelayEndsAt) {
            return new UserResponse(u.getId(), u.getUsername(), u.getFullName(), u.getEmail(),
                    u.getRole(), u.getStatus(), u.getCreatedAt(),
                    trustedContactUsername, u.isNotesLocked(), resetDelayEndsAt,
                    u.getResetNoticeAt());
        }
    }

    /* ---------------- Admin ---------------- */

    /** Admin-created accounts are ACTIVE immediately (no approval needed). */
    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 50) String username,
            @NotBlank @Size(min = 6, max = 100) String password,
            String fullName,
            @Email @Size(max = 150) String email,
            Role role) {
    }

    public record SetEnabledRequest(boolean enabled) {
    }

    /** Promote to ADMIN or demote to USER (admin panel only). */
    public record SetRoleRequest(Role role) {
    }

    /* ---------------- Lost-both reset requests ---------------- */

    /** Start a lost-both reset (answer AND recovery code both lost). */
    public record ResetRequestCreateRequest(
            @NotBlank String username) {
    }

    /**
     * Public status of a lost-both reset, so the user can follow it
     * without logging in. encryptedNotes counts the encrypted notes
     * that WILL BE DELETED when the reset completes, because the
     * encryption code that could unlock them is lost (the user is
     * warned clearly before completing).
     */
    public record ResetRequestStatusResponse(
            String username, String status,
            boolean adminApproved, boolean contactApproved, boolean inPersonVerified,
            String trustedContactUsername, LocalDateTime delayEndsAt,
            LocalDateTime codeExpiresAt, long encryptedNotes, String message) {
    }

    /** One row of the admin reset-request queue / contact inbox. */
    public record ResetRequestResponse(
            Long id, String username, String fullName, String status,
            String adminApprovedBy, LocalDateTime adminApprovedAt,
            String contactApprovedBy, LocalDateTime contactApprovedAt,
            String trustedContactUsername, boolean inPersonVerified,
            LocalDateTime delayEndsAt, LocalDateTime codeExpiresAt,
            LocalDateTime createdAt, LocalDateTime completedAt, String cancelledBy) {
    }

    /** Admin/contact approval; inPersonVerified only where the rules require it. */
    public record ResetApproveRequest(boolean inPersonVerified) {
    }

    /** The one-time completion code, shown to the admin exactly once per reveal. */
    public record ResetCodeRevealResponse(String completionCode, LocalDateTime codeExpiresAt) {
    }

    /** The user cancels their own request by proving the answer/code after all. */
    public record ResetCancelRequest(
            @NotBlank String username,
            @Size(max = 20) String code,
            @Size(max = 200) String answer) {
    }

    /** Finish a lost-both reset: code + new security Q&A + new password. */
    public record ResetCompleteRequest(
            @NotBlank String username,
            @NotBlank @Size(max = 20) String code,
            @NotBlank @Size(min = 5, max = 200) String securityQuestion,
            @NotBlank @Size(min = 2, max = 200) String securityAnswer,
            @NotBlank @Size(min = 6, max = 100) String newPassword,
            @NotBlank String confirmPassword) {
    }

    /**
     * Completion result: a FRESH recovery code for the fresh notes
     * key, shown once (this is a new start, not a reset of the old
     * code - the old code is gone forever). deletedNotes = old
     * encrypted notes removed because their encryption code was
     * lost. keySetupToken lets the browser upload the fresh wrapped
     * keys right away.
     */
    public record ResetCompleteResponse(String message, String recoveryCode,
                                        long deletedNotes, String keySetupToken) {
    }

    public record AdminUserResponse(Long id, String username, String fullName, String email,
                                    Role role, AccountStatus status, long todoCount, long noteCount,
                                    LocalDateTime createdAt) {
    }

    /** Whole-system numbers shown on the admin dashboard. */
    public record AdminStatsResponse(long totalUsers, long adminCount, long activeCount,
                                     long pendingCount, long rejectedCount, long disabledCount,
                                     long totalTodos, long completedTodos, int completionPercent,
                                     long totalNotes) {
    }

    /* ---------------- Tags ---------------- */

    public record TagRequest(
            @NotBlank @Size(max = 40) String name,
            @Size(max = 7) String color) {
    }

    public record TagResponse(Long id, String name, String color, long taskCount) {
        public static TagResponse from(Tag t, long taskCount) {
            return new TagResponse(t.getId(), t.getName(), t.getColor(), taskCount);
        }

        /** Lightweight form embedded inside a task (no task count needed). */
        public static TagResponse brief(Tag t) {
            return new TagResponse(t.getId(), t.getName(), t.getColor(), 0);
        }
    }

    /* ---------------- Todos ---------------- */

    public record TodoRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 1000) String description,
            @Size(max = 60) String category,
            LocalDate dueDate,
            Priority priority,
            TaskStatus status,
            Recurrence recurrence,
            List<Long> tagIds,
            /** Steps (subtasks); null = leave steps unchanged on update. */
            @jakarta.validation.Valid List<StepRequest> steps,
            /** Optional reminder moment (ISO local date-time); past = fires at once. */
            LocalDateTime reminderAt) {
    }

    public record TodoResponse(Long id, String title, String description, String category,
                               LocalDate dueDate, Priority priority, TaskStatus status,
                               Recurrence recurrence, List<TagResponse> tags,
                               boolean done, boolean overdue, LocalDateTime createdAt,
                               List<StepResponse> steps, int stepsDone, int stepsTotal,
                               LocalDateTime reminderAt, boolean reminderNotified) {
        public static TodoResponse from(TodoItem t) {
            List<TagResponse> tags = t.getTags().stream()
                    .map(TagResponse::brief)
                    .sorted(Comparator.comparing(TagResponse::name))
                    .toList();
            // Steps display in time order (timed steps first, then untimed).
            List<StepResponse> steps = t.getSteps().stream()
                    .sorted(Comparator.comparing(
                                    (com.nova.todomanager.model.Step s) -> s.getTimeOfDay(),
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparingInt(com.nova.todomanager.model.Step::getSortOrder))
                    .map(StepResponse::from)
                    .toList();
            return new TodoResponse(t.getId(), t.getTitle(), t.getDescription(), t.getCategory(),
                    t.getDueDate(), t.getPriority(), t.getStatus(), t.getRecurrence(), tags,
                    t.isDone(), t.isOverdue(), t.getCreatedAt(),
                    steps, t.stepsDone(), t.stepsTotal(),
                    t.getReminderAt(), t.isReminderNotified());
        }
    }

    /** One pending step of a task due today (Reminders "today's steps"). */
    public record StepReminderResponse(Long taskId, String taskTitle,
                                       Long stepId, String stepTitle, String time) {
    }

    /** Dashboard numbers for one user. */
    public record StatsResponse(long total, long completed, long pending, long inProgress,
                                long overdue, long dueToday, int completionPercent) {
    }

    /** Reminders view: what needs attention now. */
    public record RemindersResponse(List<TodoResponse> overdue,
                                    List<TodoResponse> dueToday,
                                    List<TodoResponse> upcoming,
                                    /** Today's still-pending steps, in time order. */
                                    List<StepReminderResponse> todaySteps) {
    }

    /** One day of the calendar-style grouping. */
    public record CalendarDayResponse(LocalDate date, List<TodoResponse> tasks) {
    }

    /**
     * One page of a longer list. Generics: the same record wraps
     * tasks, notes or anything else (PageResponse&lt;TodoResponse&gt;).
     */
    public record PageResponse<T>(List<T> items, int page, int size,
                                  long totalItems, int totalPages) {
        public static <T> PageResponse<T> of(List<T> all, int page, int size) {
            int safeSize = size <= 0 ? 10 : Math.min(size, 100);
            int totalPages = all.isEmpty() ? 0 : (int) Math.ceil(all.size() / (double) safeSize);
            int safePage = Math.max(0, Math.min(page, Math.max(0, totalPages - 1)));
            int from = safePage * safeSize;
            int to = Math.min(from + safeSize, all.size());
            List<T> slice = from >= all.size() ? List.of() : all.subList(from, to);
            return new PageResponse<>(slice, safePage, safeSize, all.size(), totalPages);
        }
    }

    /* ---------------- Notes (browser-encrypted) ---------------- */

    /**
     * A note as the browser sends it. New notes arrive encrypted
     * (ciphertext + IVs + key version); the plain title/content
     * fields only carry legacy notes not yet migrated. The server
     * stores what it receives and can never read encrypted notes.
     */
    public record NoteRequest(
            @Size(max = 200) String title,
            @Size(max = 5000) String content,
            boolean encrypted,
            @Size(max = 2000) String encryptedTitle,
            @Size(max = 100) String titleIv,
            @Size(max = 20000) String encryptedContent,
            @Size(max = 100) String contentIv,
            int keyVersion) {
    }

    public record NoteResponse(Long id, String title, String content,
                               boolean encrypted, String encryptedTitle, String titleIv,
                               String encryptedContent, String contentIv, int keyVersion,
                               LocalDateTime createdAt) {
        public static NoteResponse from(Note n) {
            return new NoteResponse(n.getId(), n.getTitle(), n.getContent(),
                    n.isEncrypted(), n.getEncryptedTitle(), n.getTitleIv(),
                    n.getEncryptedContent(), n.getContentIv(), n.getKeyVersion(),
                    n.getCreatedAt());
        }
    }

    /* ---------------- Guest data claim ---------------- */

    /**
     * Guest mode: before logging in, the browser keeps tasks/notes/tags
     * in localStorage. After a successful login the front end sends
     * them here once, and they become the user's own data ("claim").
     * Tags are matched by name, so guest todos reference tag names.
     */
    public record GuestTagRequest(
            @NotBlank @Size(max = 40) String name,
            @Size(max = 7) String color) {
    }

    public record GuestTodoRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 1000) String description,
            @Size(max = 60) String category,
            LocalDate dueDate,
            Priority priority,
            TaskStatus status,
            Recurrence recurrence,
            List<String> tagNames,
            /** Guest steps keep their checked state through the claim. */
            @jakarta.validation.Valid List<StepRequest> steps,
            LocalDateTime reminderAt) {
    }

    public record GuestNoteRequest(
            @Size(max = 200) String title,
            @Size(max = 5000) String content,
            boolean encrypted,
            @Size(max = 2000) String encryptedTitle,
            @Size(max = 100) String titleIv,
            @Size(max = 20000) String encryptedContent,
            @Size(max = 100) String contentIv,
            int keyVersion) {
    }

    public record GuestClaimRequest(
            List<GuestTagRequest> tags,
            List<GuestTodoRequest> todos,
            List<GuestNoteRequest> notes) {
    }

    public record GuestClaimResponse(int importedTags, int importedTodos,
                                     int importedNotes, String message) {
    }

    /* ---------------- Search & activity ---------------- */

    /** Global search result: matching tasks and notes together. */
    public record SearchResponse(String query, List<TodoResponse> todos, List<NoteResponse> notes) {
    }

    public record ActivityResponse(Long id, String username, ActivityAction action,
                                   String details, LocalDateTime createdAt) {
        public static ActivityResponse from(ActivityLog log) {
            return new ActivityResponse(log.getId(), log.getActor().getUsername(),
                    log.getAction(), log.getDetails(), log.getCreatedAt());
        }
    }
}
