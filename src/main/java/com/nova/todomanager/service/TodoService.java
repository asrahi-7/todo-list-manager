package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.dto.StepRequest;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.TaskStatus;

import java.util.List;

/** To-do operations, always scoped to the logged-in owner. */
public interface TodoService {

    List<Dtos.TodoResponse> list(AppUser owner, TaskStatus status, String category,
                                 Priority priority, Long tagId, String search, String sort);

    /** Same filters as list(), but returned one page at a time. */
    Dtos.PageResponse<Dtos.TodoResponse> listPaged(AppUser owner, TaskStatus status, String category,
                                                   Priority priority, Long tagId, String search,
                                                   String sort, int page, int size);

    Dtos.StatsResponse stats(AppUser owner);

    List<String> categories(AppUser owner);

    /** Overdue / due today / due within the next 7 days. */
    Dtos.RemindersResponse reminders(AppUser owner);

    /** Tasks grouped by due date (calendar-style view), earliest first. */
    List<Dtos.CalendarDayResponse> calendar(AppUser owner);

    /** All of the owner's tasks as CSV text (for download). */
    String exportCsv(AppUser owner);

    Dtos.TodoResponse create(AppUser owner, Dtos.TodoRequest request);

    Dtos.TodoResponse update(AppUser owner, Long id, Dtos.TodoRequest request);

    /**
     * Flips done/pending. Completing a recurring task also creates
     * its next occurrence automatically.
     */
    Dtos.TodoResponse toggle(AppUser owner, Long id);

    void delete(AppUser owner, Long id);

    /* ---------------- steps (subtasks) ---------------- */

    /** Adds one step to a task. Returns the whole updated task. */
    Dtos.TodoResponse addStep(AppUser owner, Long todoId, StepRequest request);

    /** Edits a step's title/time (checked state is kept). */
    Dtos.TodoResponse updateStep(AppUser owner, Long todoId, Long stepId, StepRequest request);

    /** Removes a step from a task. */
    Dtos.TodoResponse deleteStep(AppUser owner, Long todoId, Long stepId);

    /**
     * Checks/unchecks one step. When the last open step is checked
     * the task completes (and a recurring task creates exactly one
     * next occurrence with fresh unchecked steps); unchecking a
     * step reopens the task's progress.
     */
    Dtos.TodoResponse toggleStep(AppUser owner, Long todoId, Long stepId);
}
