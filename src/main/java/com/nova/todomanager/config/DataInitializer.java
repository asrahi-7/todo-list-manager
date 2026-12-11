package com.nova.todomanager.config;

import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Note;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Recurrence;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.model.Tag;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import com.nova.todomanager.repository.UserRepository;
import com.nova.todomanager.service.ActivityService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Set;

/**
 * Runs once at startup. Demo accounts are seeded ONLY from environment
 * variables - no credentials live in the source code:
 *  - SEED_ADMIN_PASSWORD (+ SEED_ADMIN_ANSWER / SEED_ADMIN_CODE)
 *  - SEED_RAHI_PASSWORD  (+ SEED_RAHI_ANSWER / SEED_RAHI_CODE)
 *  - SEED_GUEST_PASSWORD (+ SEED_GUEST_ANSWER / SEED_GUEST_CODE)
 * An account is created only when its password variable is set (rahi
 * also gets demo tasks/tags/notes; guest starts PENDING so the
 * approval flow can be shown). Existing accounts are never modified,
 * so production data is untouched when the variables are absent.
 */
@Component
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final TodoRepository todoRepository;
    private final NoteRepository noteRepository;
    private final TagRepository tagRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivityService activityService;

    public DataInitializer(UserRepository userRepository, TodoRepository todoRepository,
                           NoteRepository noteRepository, TagRepository tagRepository,
                           PasswordEncoder passwordEncoder, ActivityService activityService) {
        this.userRepository = userRepository;
        this.todoRepository = todoRepository;
        this.noteRepository = noteRepository;
        this.tagRepository = tagRepository;
        this.passwordEncoder = passwordEncoder;
        this.activityService = activityService;
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? null : value;
    }

    @Override
    public void run(String... args) {
        ensureDemoSecurityDefaults();
        if (userRepository.count() > 0) {
            return;
        }
        String adminPassword = env("SEED_ADMIN_PASSWORD");
        String rahiPassword = env("SEED_RAHI_PASSWORD");
        String guestPassword = env("SEED_GUEST_PASSWORD");
        if (adminPassword == null && rahiPassword == null && guestPassword == null) {
            return; // no seed credentials provided - start empty
        }
        AppUser admin = adminPassword == null ? null : userRepository.save(new AppUser(
                "admin", passwordEncoder.encode(adminPassword), "Administrator",
                "admin@todomanager.local", Role.ADMIN, AccountStatus.ACTIVE));

        AppUser rahi = rahiPassword == null ? null : userRepository.save(new AppUser(
                "rahi", passwordEncoder.encode(rahiPassword), "Md Ashfaq Shahamat Rahi",
                "rahi@example.com", Role.USER, AccountStatus.ACTIVE));

        // A self-registered account waiting in the approval queue,
        // so the Admin Panel demo shows the approval flow immediately.
        if (guestPassword != null) {
            AppUser guest = userRepository.save(new AppUser(
                    "guest", passwordEncoder.encode(guestPassword), "Guest Student",
                    "guest@example.com", Role.USER, AccountStatus.PENDING));
            activityService.log(guest, ActivityAction.REGISTERED,
                    "Registered a new account (waiting for admin approval)");
        }

        if (rahi == null) {
            ensureDemoSecurityDefaults();
            return;
        }
        // Coloured tags for the demo user
        Tag urgent = tagRepository.save(new Tag("Urgent", "#e53935", rahi));
        Tag study = tagRepository.save(new Tag("Study", "#2563eb", rahi));
        Tag project = tagRepository.save(new Tag("Project", "#16a34a", rahi));

        TodoItem t1 = new TodoItem("Prepare OOP project demo",
                "Practise the 2-minute demo script before the show",
                "Project", LocalDate.now().plusDays(1), Priority.HIGH, rahi);
        t1.setStatus(TaskStatus.IN_PROGRESS);
        t1.setTags(Set.of(urgent, project));
        todoRepository.save(t1);

        TodoItem t2 = new TodoItem("Revise Java Collections",
                "ArrayList vs LinkedList, HashMap basics",
                "Study", LocalDate.now().plusDays(2), Priority.MEDIUM, rahi);
        t2.setTags(Set.of(study));
        todoRepository.save(t2);

        TodoItem t3 = new TodoItem("Finish lab report",
                "Print and sign before submission",
                "Study", LocalDate.now().minusDays(1), Priority.LOW, rahi);
        t3.setStatus(TaskStatus.COMPLETED);
        t3.setTags(Set.of(study));
        todoRepository.save(t3);

        TodoItem t4 = new TodoItem("Buy project components",
                "Breadboard, LEDs and resistors for the EDC project",
                "Personal", LocalDate.now().minusDays(2), Priority.HIGH, rahi);
        t4.setTags(Set.of(urgent));
        todoRepository.save(t4);

        // A weekly recurring task: completing it creates next week's copy.
        TodoItem t5 = new TodoItem("Weekly revision: OOP notes",
                "Re-read this week's OOP lecture notes",
                "Study", LocalDate.now(), Priority.MEDIUM, rahi);
        t5.setRecurrence(Recurrence.WEEKLY);
        t5.setSeriesId(java.util.UUID.randomUUID().toString());
        t5.setTags(Set.of(study));
        todoRepository.save(t5);

        // A daily task with timed steps: the five daily prayers.
        // Checking every step completes today and creates tomorrow's
        // copy with all steps unchecked again.
        TodoItem t6 = new TodoItem("Namaz",
                "Five daily prayers - check each one as you pray",
                "Personal", LocalDate.now(), Priority.HIGH, rahi);
        t6.setRecurrence(Recurrence.DAILY);
        t6.setSeriesId(java.util.UUID.randomUUID().toString());
        String[][] prayers = {
                {"Fajr", "05:00"}, {"Dhuhr", "13:00"}, {"Asr", "16:30"},
                {"Maghrib", "18:00"}, {"Isha", "20:00"}};
        for (int i = 0; i < prayers.length; i++) {
            com.nova.todomanager.model.Step step = new com.nova.todomanager.model.Step(
                    prayers[i][0], java.time.LocalTime.parse(prayers[i][1]), i, t6);
            step.setDone(i < 2);
            t6.getSteps().add(step);
        }
        t6.syncStatusWithSteps();
        todoRepository.save(t6);

        noteRepository.save(new Note("Demo reminder",
                "Show: register -> admin approves -> login -> add task with tags -> complete the weekly task (next week appears) -> reminders -> admin panel -> logout and login again to prove data is saved.",
                rahi));
        noteRepository.save(new Note("Viva one-liners",
                "Encapsulation = private fields + getters/setters. Inheritance = BaseEntity parent class. Polymorphism = service interfaces + Recurrence enum. Approval flow = AccountStatus enum (PENDING -> ACTIVE). Data lives in SQL tables via JPA.",
                rahi));
        if (admin != null) {
            noteRepository.save(new Note("Admin note",
                    "Approve new registrations from the Pending Approvals section, or create users directly (they start ACTIVE).",
                    admin));
            activityService.log(admin, ActivityAction.USER_CREATED, "System seeded demo accounts");
        }

        activityService.log(rahi, ActivityAction.TASK_CREATED, "Created task 'Prepare OOP project demo'");

        ensureDemoSecurityDefaults();
    }

    /**
     * Gives the demo accounts a security question, answer and 8-digit
     * recovery code from environment variables (SEED_*_ANSWER /
     * SEED_*_CODE), so the forgot-password flow can be demonstrated.
     * Runs on every startup but only fills accounts that do not have
     * them yet, so user-changed values are never overwritten. When the
     * variables are absent nothing is set.
     */
    private void ensureDemoSecurityDefaults() {
        setSecurityIfMissing("admin", "What is your favourite subject?",
                env("SEED_ADMIN_ANSWER"), env("SEED_ADMIN_CODE"));
        setSecurityIfMissing("rahi", "What is your university name?",
                env("SEED_RAHI_ANSWER"), env("SEED_RAHI_CODE"));
        setSecurityIfMissing("guest", "What is your favourite colour?",
                env("SEED_GUEST_ANSWER"), env("SEED_GUEST_CODE"));
    }

    private void setSecurityIfMissing(String username, String question,
                                      String answer, String code) {
        if (answer == null || code == null) {
            return;
        }
        userRepository.findByUsername(username).ifPresent(user -> {
            if (user.getSecurityQuestion() == null) {
                user.setSecurityQuestion(question);
                user.setSecurityAnswerHash(passwordEncoder.encode(
                        com.nova.todomanager.service.SecurityUtil.normalizeAnswer(answer)));
                user.setRecoveryCodeHash(passwordEncoder.encode(code));
                userRepository.save(user);
            }
        });
    }
}
