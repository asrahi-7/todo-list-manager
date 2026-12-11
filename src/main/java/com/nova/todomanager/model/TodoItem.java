package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.CascadeType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One to-do task belonging to exactly one user (its owner).
 * A task can carry several coloured {@link Tag}s (many-to-many:
 * one task has many tags, one tag labels many tasks) and can repeat
 * daily / weekly / monthly through {@link Recurrence}.
 */
@Entity
@Table(name = "todo_items")
public class TodoItem extends BaseEntity {

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 1000)
    private String description;

    @Column(length = 60)
    private String category;

    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Priority priority = Priority.MEDIUM;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TaskStatus status = TaskStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20,
            columnDefinition = "varchar(20) not null default 'NONE'")
    private Recurrence recurrence = Recurrence.NONE;

    /**
     * Identifies one recurring series: every occurrence created from
     * the same repeating task shares this id. Completing an
     * occurrence creates the next day's occurrence only if the series
     * does not already have one for that date, so rapid or repeated
     * clicks can never duplicate a day. Null for non-recurring tasks
     * and for rows created before this column existed.
     */
    @Column(length = 36)
    private String seriesId;

    /**
     * Optional reminder moment. A background scheduler thread scans
     * for reminders whose time has come, marks them notified and
     * writes a REMINDER_FIRED entry into the activity log.
     * Changing this value re-arms the reminder (notified = false).
     */
    private LocalDateTime reminderAt;

    /** True once the scheduler has fired this reminder. */
    @Column(nullable = false,
            columnDefinition = "boolean not null default false")
    private boolean reminderNotified = false;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private AppUser owner;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "todo_tags",
            joinColumns = @JoinColumn(name = "todo_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id"))
    private Set<Tag> tags = new HashSet<>();

    /**
     * Steps (subtasks) of this task — composition: steps live and
     * die with their task (cascade + orphan removal). A task with
     * steps derives its status from them: all steps checked means
     * the task is complete; some checked means in progress.
     */
    @OneToMany(mappedBy = "task", cascade = CascadeType.ALL,
            orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("sortOrder ASC")
    private List<Step> steps = new ArrayList<>();

    public TodoItem() {
    }

    public TodoItem(String title, String description, String category, LocalDate dueDate,
                    Priority priority, AppUser owner) {
        this.title = title;
        this.description = description;
        this.category = (category == null || category.isBlank()) ? "General" : category.trim();
        this.dueDate = dueDate;
        this.priority = priority == null ? Priority.MEDIUM : priority;
        this.owner = owner;
    }

    /** Checkbox behaviour: COMPLETED <-> PENDING (IN_PROGRESS completes too). */
    public void toggleDone() {
        this.status = (this.status == TaskStatus.COMPLETED)
                ? TaskStatus.PENDING : TaskStatus.COMPLETED;
    }

    public boolean isDone() {
        return status == TaskStatus.COMPLETED;
    }

    /** Overdue = due date passed and the task is not completed yet. */
    public boolean isOverdue() {
        return dueDate != null && !isDone() && dueDate.isBefore(LocalDate.now());
    }

    /** Due today and not completed yet (used by the Reminders view). */
    public boolean isDueToday() {
        return dueDate != null && !isDone() && dueDate.equals(LocalDate.now());
    }

    public boolean isRecurring() {
        return recurrence != null && recurrence != Recurrence.NONE;
    }

    // ---------- steps ----------

    public boolean hasSteps() {
        return steps != null && !steps.isEmpty();
    }

    public int stepsTotal() {
        return steps == null ? 0 : steps.size();
    }

    public int stepsDone() {
        if (steps == null) {
            return 0;
        }
        int done = 0;
        for (Step step : steps) {
            if (step.isDone()) {
                done++;
            }
        }
        return done;
    }

    public boolean allStepsDone() {
        return hasSteps() && stepsDone() == stepsTotal();
    }

    /**
     * Derives the task status from its steps: all checked ->
     * COMPLETED, some checked -> IN_PROGRESS, none -> PENDING.
     * Tasks without steps keep their manually set status.
     */
    public void syncStatusWithSteps() {
        if (!hasSteps()) {
            return;
        }
        if (allStepsDone()) {
            status = TaskStatus.COMPLETED;
        } else if (stepsDone() > 0) {
            status = TaskStatus.IN_PROGRESS;
        } else {
            status = TaskStatus.PENDING;
        }
    }

    /** Marks every step checked (task-level complete) or unchecked (reopen). */
    public void setAllStepsDone(boolean done) {
        if (steps != null) {
            for (Step step : steps) {
                step.setDone(done);
            }
        }
    }

    /**
     * Builds the next occurrence of a recurring task: same title,
     * description, category, priority and tags, but with the next
     * due date and a fresh PENDING status. Returns null for
     * non-recurring tasks or tasks without a due date.
     */
    public TodoItem nextOccurrence() {
        if (!isRecurring() || dueDate == null) {
            return null;
        }
        TodoItem next = new TodoItem(title, description, category,
                recurrence.nextDate(dueDate), priority, owner);
        next.setRecurrence(recurrence);
        // The reminder moves with the occurrence: same distance
        // before the due date, armed again (notified = false).
        if (reminderAt != null) {
            long shiftDays = java.time.temporal.ChronoUnit.DAYS
                    .between(dueDate, next.getDueDate());
            next.setReminderAt(reminderAt.plusDays(shiftDays));
        }
        next.setSeriesId(seriesId);
        next.setTags(new HashSet<>(tags));
        // Steps start fresh tomorrow: same titles/times, all unchecked.
        if (steps != null) {
            for (Step step : steps) {
                next.getSteps().add(step.copyFor(next));
            }
        }
        return next;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public Priority getPriority() {
        return priority;
    }

    public void setPriority(Priority priority) {
        this.priority = priority;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = (category == null || category.isBlank()) ? "General" : category.trim();
    }

    public TaskStatus getStatus() {
        return status;
    }

    public void setStatus(TaskStatus status) {
        this.status = status == null ? TaskStatus.PENDING : status;
    }

    public Recurrence getRecurrence() {
        return recurrence;
    }

    public void setRecurrence(Recurrence recurrence) {
        this.recurrence = recurrence == null ? Recurrence.NONE : recurrence;
    }

    public String getSeriesId() {
        return seriesId;
    }

    public void setSeriesId(String seriesId) {
        this.seriesId = seriesId;
    }

    public LocalDateTime getReminderAt() {
        return reminderAt;
    }

    public void setReminderAt(LocalDateTime reminderAt) {
        this.reminderAt = reminderAt;
    }

    public boolean isReminderNotified() {
        return reminderNotified;
    }

    public void setReminderNotified(boolean reminderNotified) {
        this.reminderNotified = reminderNotified;
    }

    public AppUser getOwner() {
        return owner;
    }

    public void setOwner(AppUser owner) {
        this.owner = owner;
    }

    public Set<Tag> getTags() {
        return tags;
    }

    public void setTags(Set<Tag> tags) {
        this.tags = tags == null ? new HashSet<>() : tags;
    }

    public List<Step> getSteps() {
        return steps;
    }

    public void setSteps(List<Step> steps) {
        this.steps = steps == null ? new ArrayList<>() : steps;
    }
}
