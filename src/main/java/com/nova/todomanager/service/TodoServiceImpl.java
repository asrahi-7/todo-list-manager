package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.dto.StepRequest;
import com.nova.todomanager.exception.NotFoundException;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Step;
import com.nova.todomanager.model.Tag;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Filtering, searching, sorting, grouping and pagination are done
 * with Java Streams, Comparator objects and Collections (List, Set,
 * Map) after fetching the owner's tasks - simple to explain and
 * easy to extend. Every change is written to the activity log.
 */
@Service
public class TodoServiceImpl implements TodoService {

    private final TodoRepository todoRepository;
    private final TagRepository tagRepository;
    private final ActivityService activityService;

    public TodoServiceImpl(TodoRepository todoRepository, TagRepository tagRepository,
                           ActivityService activityService) {
        this.todoRepository = todoRepository;
        this.tagRepository = tagRepository;
        this.activityService = activityService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Dtos.TodoResponse> list(AppUser owner, TaskStatus status, String category,
                                        Priority priority, Long tagId, String search, String sort) {
        return filterAndSort(owner, status, category, priority, tagId, search, sort)
                .stream().map(Dtos.TodoResponse::from).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Dtos.PageResponse<Dtos.TodoResponse> listPaged(AppUser owner, TaskStatus status,
                                                          String category, Priority priority,
                                                          Long tagId, String search, String sort,
                                                          int page, int size) {
        List<Dtos.TodoResponse> all = list(owner, status, category, priority, tagId, search, sort);
        return Dtos.PageResponse.of(all, page, size);
    }

    @Override
    public Dtos.StatsResponse stats(AppUser owner) {
        List<TodoItem> items = todoRepository.findByOwnerIdOrderByIdDesc(owner.getId());
        long total = items.size();
        long completed = items.stream().filter(t -> t.getStatus() == TaskStatus.COMPLETED).count();
        long inProgress = items.stream().filter(t -> t.getStatus() == TaskStatus.IN_PROGRESS).count();
        long pending = items.stream().filter(t -> t.getStatus() == TaskStatus.PENDING).count();
        long overdue = items.stream().filter(TodoItem::isOverdue).count();
        long dueToday = items.stream().filter(TodoItem::isDueToday).count();
        int percent = total == 0 ? 0 : (int) Math.round(completed * 100.0 / total);
        return new Dtos.StatsResponse(total, completed, pending, inProgress, overdue, dueToday, percent);
    }

    @Override
    public List<String> categories(AppUser owner) {
        return todoRepository.findByOwnerIdOrderByIdDesc(owner.getId()).stream()
                .map(TodoItem::getCategory)
                .distinct()
                .sorted()
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Dtos.RemindersResponse reminders(AppUser owner) {
        LocalDate today = LocalDate.now();
        List<TodoItem> open = todoRepository.findByOwnerIdOrderByIdDesc(owner.getId()).stream()
                .filter(t -> !t.isDone() && t.getDueDate() != null)
                .sorted(Comparator.comparing(TodoItem::getDueDate))
                .toList();
        List<Dtos.TodoResponse> overdue = open.stream()
                .filter(TodoItem::isOverdue).map(Dtos.TodoResponse::from).toList();
        List<Dtos.TodoResponse> dueToday = open.stream()
                .filter(TodoItem::isDueToday).map(Dtos.TodoResponse::from).toList();
        List<Dtos.TodoResponse> upcoming = open.stream()
                .filter(t -> t.getDueDate().isAfter(today) && !t.getDueDate().isAfter(today.plusDays(7)))
                .map(Dtos.TodoResponse::from).toList();
        // Today's still-pending steps across all of today's tasks,
        // in time order (timed steps first, untimed last).
        DateTimeFormatter timeFormat = DateTimeFormatter.ofPattern("HH:mm");
        List<Dtos.StepReminderResponse> todaySteps = open.stream()
                .filter(TodoItem::isDueToday)
                .flatMap(t -> t.getSteps().stream()
                        .filter(step -> !step.isDone())
                        .map(step -> new Dtos.StepReminderResponse(
                                t.getId(), t.getTitle(), step.getId(), step.getTitle(),
                                step.getTimeOfDay() == null ? null
                                        : step.getTimeOfDay().format(timeFormat))))
                .sorted(Comparator.comparing(Dtos.StepReminderResponse::time,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return new Dtos.RemindersResponse(overdue, dueToday, upcoming, todaySteps);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Dtos.CalendarDayResponse> calendar(AppUser owner) {
        // Group by due date into a sorted Map (TreeMap keeps dates in order).
        Map<LocalDate, List<TodoItem>> byDate = todoRepository
                .findByOwnerIdOrderByIdDesc(owner.getId()).stream()
                .filter(t -> t.getDueDate() != null)
                .collect(Collectors.groupingBy(TodoItem::getDueDate, TreeMap::new, Collectors.toList()));
        return byDate.entrySet().stream()
                .map(e -> new Dtos.CalendarDayResponse(e.getKey(),
                        e.getValue().stream()
                                .sorted(Comparator.comparing(TodoItem::isDone)
                                        .thenComparing(t -> t.getPriority().ordinal(),
                                                Comparator.reverseOrder()))
                                .map(Dtos.TodoResponse::from).toList()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public String exportCsv(AppUser owner) {
        StringBuilder csv = new StringBuilder();
        csv.append("ID,Title,Description,Category,Due Date,Priority,Status,Recurrence,Tags,Steps,Created At\n");
        for (TodoItem t : todoRepository.findByOwnerIdOrderByIdDesc(owner.getId())) {
            String tags = t.getTags().stream().map(Tag::getName).sorted()
                    .collect(Collectors.joining("; "));
            csv.append(t.getId()).append(',')
                    .append(csvCell(t.getTitle())).append(',')
                    .append(csvCell(t.getDescription())).append(',')
                    .append(csvCell(t.getCategory())).append(',')
                    .append(t.getDueDate() == null ? "" : t.getDueDate()).append(',')
                    .append(t.getPriority()).append(',')
                    .append(t.getStatus()).append(',')
                    .append(t.getRecurrence()).append(',')
                    .append(csvCell(tags)).append(',')
                    .append(t.hasSteps() ? t.stepsDone() + "/" + t.stepsTotal() : "").append(',')
                    .append(t.getCreatedAt() == null ? "" : t.getCreatedAt())
                    .append('\n');
        }
        return csv.toString();
    }

    @Override
    @Transactional
    public Dtos.TodoResponse create(AppUser owner, Dtos.TodoRequest request) {
        TodoItem item = new TodoItem(request.title(), request.description(), request.category(),
                request.dueDate(), request.priority(), owner);
        if (request.status() != null) {
            item.setStatus(request.status());
        }
        item.setRecurrence(request.recurrence());
        ensureSeriesId(item);
        item.setReminderAt(request.reminderAt());
        item.setReminderNotified(false);
        item.setTags(resolveTags(owner, request.tagIds()));
        applySteps(item, request.steps());
        item.syncStatusWithSteps();
        TodoItem saved = todoRepository.save(item);
        activityService.log(owner, ActivityAction.TASK_CREATED, "Created task '" + saved.getTitle() + "'");
        return Dtos.TodoResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.TodoResponse update(AppUser owner, Long id, Dtos.TodoRequest request) {
        TodoItem item = findOwned(owner, id);
        boolean wasDone = item.isDone();
        item.setTitle(request.title());
        item.setDescription(request.description());
        item.setCategory(request.category());
        item.setDueDate(request.dueDate());
        if (request.priority() != null) {
            item.setPriority(request.priority());
        }
        if (request.status() != null) {
            item.setStatus(request.status());
        }
        item.setRecurrence(request.recurrence());
        ensureSeriesId(item);
        // A new reminder moment re-arms the reminder: the background
        // scheduler will fire it again when the new time comes.
        if (!java.util.Objects.equals(item.getReminderAt(), request.reminderAt())) {
            item.setReminderAt(request.reminderAt());
            item.setReminderNotified(false);
        }
        item.setTags(resolveTags(owner, request.tagIds()));
        if (request.steps() != null) {
            applySteps(item, request.steps());
        }
        item.syncStatusWithSteps();
        TodoItem saved = todoRepository.save(item);
        activityService.log(owner, ActivityAction.TASK_UPDATED, "Updated task '" + saved.getTitle() + "'");
        handleCompletion(owner, saved, wasDone);
        return Dtos.TodoResponse.from(saved);
    }

    /**
     * Completing a recurring task finishes ONLY that day's
     * occurrence and creates exactly one next occurrence (unchecked)
     * for the next scheduled day — future days are never completed
     * automatically; each day needs its own click. Creation is
     * idempotent: if the series already has an occurrence for that
     * next date (double-click, reopen + complete again, retried
     * request), no duplicate is created.
     */
    @Override
    @Transactional
    public Dtos.TodoResponse toggle(AppUser owner, Long id) {
        TodoItem item = findOwned(owner, id);
        boolean wasDone = item.isDone();
        if (item.hasSteps()) {
            // Task-level click checks (or unchecks) every step at once.
            item.setAllStepsDone(!wasDone);
            item.syncStatusWithSteps();
        } else {
            item.toggleDone();
        }
        TodoItem saved = todoRepository.save(item);
        if (!handleCompletion(owner, saved, wasDone)) {
            activityService.log(owner, ActivityAction.TASK_REOPENED,
                    "Reopened task '" + saved.getTitle() + "'");
        }
        return Dtos.TodoResponse.from(saved);
    }

    /**
     * When a task has just become completed, creates exactly one
     * next occurrence for recurring tasks (idempotent — see toggle)
     * and logs TASK_COMPLETED. Returns true when it handled a fresh
     * completion. Shared by toggle, step toggles and edits, so the
     * per-day rule holds no matter which control completes the task.
     */
    private boolean handleCompletion(AppUser owner, TodoItem saved, boolean wasDone) {
        if (wasDone || !saved.isDone()) {
            return false;
        }
        String detail = "Completed task '" + saved.getTitle() + "'";
        TodoItem next = saved.nextOccurrence();
        if (next != null && !nextOccurrenceExists(owner, saved, next)) {
            todoRepository.save(next);
            detail += " - next occurrence created for " + next.getDueDate();
        }
        activityService.log(owner, ActivityAction.TASK_COMPLETED, detail);
        return true;
    }

    /* ---------------- steps ---------------- */

    @Override
    @Transactional
    public Dtos.TodoResponse addStep(AppUser owner, Long todoId, StepRequest request) {
        TodoItem item = findOwned(owner, todoId);
        boolean wasDone = item.isDone();
        Step step = new Step(request.title().trim(), parseTime(request.time()),
                item.getSteps().size(), item);
        item.getSteps().add(step);
        item.syncStatusWithSteps();
        TodoItem saved = todoRepository.save(item);
        activityService.log(owner, ActivityAction.TASK_UPDATED,
                "Added step '" + step.getTitle() + "' to '" + saved.getTitle() + "'");
        handleCompletion(owner, saved, wasDone);
        return Dtos.TodoResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.TodoResponse updateStep(AppUser owner, Long todoId, Long stepId, StepRequest request) {
        TodoItem item = findOwned(owner, todoId);
        Step step = findStep(item, stepId);
        step.setTitle(request.title().trim());
        step.setTimeOfDay(parseTime(request.time()));
        TodoItem saved = todoRepository.save(item);
        activityService.log(owner, ActivityAction.TASK_UPDATED,
                "Edited step '" + step.getTitle() + "' of '" + saved.getTitle() + "'");
        return Dtos.TodoResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.TodoResponse deleteStep(AppUser owner, Long todoId, Long stepId) {
        TodoItem item = findOwned(owner, todoId);
        boolean wasDone = item.isDone();
        Step step = findStep(item, stepId);
        String stepTitle = step.getTitle();
        item.getSteps().remove(step);
        item.syncStatusWithSteps();
        TodoItem saved = todoRepository.save(item);
        activityService.log(owner, ActivityAction.TASK_UPDATED,
                "Removed step '" + stepTitle + "' from '" + saved.getTitle() + "'");
        handleCompletion(owner, saved, wasDone);
        return Dtos.TodoResponse.from(saved);
    }

    @Override
    @Transactional
    public Dtos.TodoResponse toggleStep(AppUser owner, Long todoId, Long stepId) {
        TodoItem item = findOwned(owner, todoId);
        boolean wasDone = item.isDone();
        Step step = findStep(item, stepId);
        step.setDone(!step.isDone());
        item.syncStatusWithSteps();
        TodoItem saved = todoRepository.save(item);
        String progress = saved.stepsDone() + "/" + saved.stepsTotal();
        activityService.log(owner,
                step.isDone() ? ActivityAction.STEP_COMPLETED : ActivityAction.STEP_REOPENED,
                (step.isDone() ? "Checked" : "Unchecked") + " step '" + step.getTitle()
                        + "' of '" + saved.getTitle() + "' (" + progress + ")");
        handleCompletion(owner, saved, wasDone);
        return Dtos.TodoResponse.from(saved);
    }

    /** A step of another task (or another user) is "not found". */
    private Step findStep(TodoItem item, Long stepId) {
        return item.getSteps().stream()
                .filter(step -> step.getId() != null && step.getId().equals(stepId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Step not found"));
    }

    /**
     * Reconciles the task's steps with the submitted list: steps
     * sent with an id keep their identity and checked state (title
     * and time are updated), steps without an id are new, and steps
     * missing from the list are removed. Order follows the list.
     */
    private void applySteps(TodoItem item, List<StepRequest> requested) {
        if (requested == null) {
            return;
        }
        List<Step> reconciled = new ArrayList<>();
        int order = 0;
        for (StepRequest req : requested) {
            Step step = null;
            if (req.id() != null) {
                for (Step existing : item.getSteps()) {
                    if (req.id().equals(existing.getId())) {
                        step = existing;
                        break;
                    }
                }
            }
            if (step == null) {
                step = new Step(req.title().trim(), parseTime(req.time()), order, item);
                if (req.done() != null) {
                    step.setDone(req.done());
                }
            } else {
                step.setTitle(req.title().trim());
                step.setTimeOfDay(parseTime(req.time()));
                step.setSortOrder(order);
                if (req.done() != null) {
                    step.setDone(req.done());
                }
            }
            reconciled.add(step);
            order++;
        }
        item.getSteps().clear();
        item.getSteps().addAll(reconciled);
    }

    /** Parses "HH:mm" (blank/null = no time). Invalid input -> 400 via IllegalArgument. */
    private LocalTime parseTime(String time) {
        if (time == null || time.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(time.trim(), DateTimeFormatter.ofPattern("HH:mm"));
        } catch (DateTimeParseException e) {
            throw new com.nova.todomanager.exception.ApiException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Step time must look like 05:30");
        }
    }

    /** Recurring tasks carry a series id shared by all their occurrences. */
    private void ensureSeriesId(TodoItem item) {
        if (item.isRecurring() && (item.getSeriesId() == null || item.getSeriesId().isBlank())) {
            item.setSeriesId(java.util.UUID.randomUUID().toString());
        }
    }

    private boolean nextOccurrenceExists(AppUser owner, TodoItem current, TodoItem next) {
        if (current.getSeriesId() != null && !current.getSeriesId().isBlank()) {
            return todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(
                    owner.getId(), current.getSeriesId(), next.getDueDate());
        }
        // Legacy rows without a series id: match the series by title + recurrence.
        return todoRepository.existsByOwnerIdAndTitleAndRecurrenceAndDueDate(
                owner.getId(), current.getTitle(), current.getRecurrence(), next.getDueDate());
    }

    @Override
    @Transactional
    public void delete(AppUser owner, Long id) {
        TodoItem item = findOwned(owner, id);
        String title = item.getTitle();
        todoRepository.delete(item);
        activityService.log(owner, ActivityAction.TASK_DELETED, "Deleted task '" + title + "'");
    }

    /* ---------------- helpers ---------------- */

    private List<TodoItem> filterAndSort(AppUser owner, TaskStatus status, String category,
                                         Priority priority, Long tagId, String search, String sort) {
        List<TodoItem> items = todoRepository.findByOwnerIdOrderByIdDesc(owner.getId());

        // Combined filters (each one only applies when provided)
        if (status != null) {
            items = items.stream().filter(t -> t.getStatus() == status).toList();
        }
        if (category != null && !category.isBlank()) {
            items = items.stream()
                    .filter(t -> t.getCategory().equalsIgnoreCase(category.trim()))
                    .toList();
        }
        if (priority != null) {
            items = items.stream().filter(t -> t.getPriority() == priority).toList();
        }
        if (tagId != null) {
            items = items.stream()
                    .filter(t -> t.getTags().stream().anyMatch(tag -> tag.getId().equals(tagId)))
                    .toList();
        }
        if (search != null && !search.isBlank()) {
            String keyword = search.trim().toLowerCase();
            items = items.stream()
                    .filter(t -> t.getTitle().toLowerCase().contains(keyword)
                            || (t.getDescription() != null
                                && t.getDescription().toLowerCase().contains(keyword))
                            || t.getTags().stream().anyMatch(
                                tag -> tag.getName().toLowerCase().contains(keyword)))
                    .toList();
        }

        // Sorting: unfinished tasks first, then the chosen order
        Comparator<TodoItem> byDue = Comparator.comparing(
                TodoItem::getDueDate, Comparator.nullsLast(Comparator.naturalOrder()));
        Comparator<TodoItem> byPriority = Comparator.comparing(
                (TodoItem t) -> t.getPriority().ordinal()).reversed();
        Comparator<TodoItem> byCreated = Comparator.comparing(
                TodoItem::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())).reversed();

        Comparator<TodoItem> chosen = switch (sort == null ? "dueDate" : sort) {
            case "priority" -> byPriority.thenComparing(byDue);
            case "created" -> byCreated;
            default -> byDue.thenComparing(byPriority);
        };
        return items.stream()
                .sorted(Comparator.comparing(TodoItem::isDone).thenComparing(chosen))
                .toList();
    }

    /** Turns tag ids from the request into the owner's Tag objects. */
    private Set<Tag> resolveTags(AppUser owner, List<Long> tagIds) {
        Set<Tag> result = new HashSet<>();
        if (tagIds == null) {
            return result;
        }
        for (Long tagId : tagIds) {
            Tag tag = tagRepository.findByIdAndOwnerId(tagId, owner.getId())
                    .orElseThrow(() -> new NotFoundException("Tag not found: " + tagId));
            result.add(tag);
        }
        return result;
    }

    /** Wraps a CSV cell in quotes when it contains commas/quotes/newlines. */
    private String csvCell(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    /** A task of another user is treated as "not found" - privacy by design. */
    private TodoItem findOwned(AppUser owner, Long id) {
        return todoRepository.findByIdAndOwnerId(id, owner.getId())
                .orElseThrow(() -> new NotFoundException("Task not found"));
    }
}
