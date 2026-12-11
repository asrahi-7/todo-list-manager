package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.NotFoundException;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Recurrence;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for the to-do business rules (repositories are mocked). */
@ExtendWith(MockitoExtension.class)
class TodoServiceImplTest {

    @Mock
    private TodoRepository todoRepository;

    @Mock
    private TagRepository tagRepository;

    @Mock
    private ActivityService activityService;

    private TodoServiceImpl service;
    private AppUser owner;

    @BeforeEach
    void setUp() {
        service = new TodoServiceImpl(todoRepository, tagRepository, activityService);
        owner = new AppUser("rahi", "hash", "Rahi", Role.USER);
    }

    private TodoItem item(String title, TaskStatus status, LocalDate due) {
        TodoItem t = new TodoItem(title, null, "Study", due, Priority.HIGH, owner);
        t.setStatus(status);
        return t;
    }

    @Test
    void statsCountsStatusesOverdueAndDueToday() {
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(
                item("a", TaskStatus.COMPLETED, LocalDate.now().minusDays(1)),
                item("b", TaskStatus.PENDING, LocalDate.now().minusDays(2)),
                item("c", TaskStatus.IN_PROGRESS, LocalDate.now()),
                item("d", TaskStatus.PENDING, LocalDate.now().plusDays(3))));

        Dtos.StatsResponse s = service.stats(owner);

        assertEquals(4, s.total());
        assertEquals(1, s.completed());
        assertEquals(2, s.pending());
        assertEquals(1, s.inProgress());
        assertEquals(1, s.overdue());
        assertEquals(1, s.dueToday());
        assertEquals(25, s.completionPercent());
    }

    @Test
    void listFiltersByStatus() {
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(
                item("done one", TaskStatus.COMPLETED, null),
                item("open one", TaskStatus.PENDING, null)));

        List<Dtos.TodoResponse> result = service.list(owner, TaskStatus.PENDING, null, null, null, null, null);

        assertEquals(1, result.size());
        assertEquals("open one", result.get(0).title());
    }

    @Test
    void pagedListSlicesAndReportsTotals() {
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(
                item("t1", TaskStatus.PENDING, null),
                item("t2", TaskStatus.PENDING, null),
                item("t3", TaskStatus.PENDING, null),
                item("t4", TaskStatus.PENDING, null),
                item("t5", TaskStatus.PENDING, null),
                item("t6", TaskStatus.PENDING, null),
                item("t7", TaskStatus.PENDING, null)));

        Dtos.PageResponse<Dtos.TodoResponse> page2 =
                service.listPaged(owner, null, null, null, null, null, null, 1, 3);

        assertEquals(7, page2.totalItems());
        assertEquals(3, page2.totalPages());
        assertEquals(1, page2.page());
        assertEquals(3, page2.items().size());
    }

    @Test
    void toggleFlipsStatus() {
        TodoItem t = item("x", TaskStatus.PENDING, null);
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.TodoResponse r = service.toggle(owner, 1L);

        assertTrue(r.done());
        assertEquals(TaskStatus.COMPLETED, r.status());
    }

    @Test
    void completingWeeklyTaskCreatesNextOccurrence() {
        TodoItem weekly = item("Weekly revision", TaskStatus.PENDING, LocalDate.now());
        weekly.setRecurrence(Recurrence.WEEKLY);
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(weekly));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.toggle(owner, 1L);

        // save() is called twice: the completed task + next week's copy.
        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository, times(2)).save(captor.capture());
        TodoItem next = captor.getAllValues().get(1);
        assertEquals(LocalDate.now().plusWeeks(1), next.getDueDate());
        assertEquals(TaskStatus.PENDING, next.getStatus());
        assertEquals(Recurrence.WEEKLY, next.getRecurrence());
    }

    /* ---------- Per-day recurring completion (no cascade, no duplicates) ---------- */

    private TodoItem daily(String seriesId, LocalDate due) {
        TodoItem t = item("Daily exercise", TaskStatus.PENDING, due);
        t.setRecurrence(Recurrence.DAILY);
        t.setSeriesId(seriesId);
        return t;
    }

    @Test
    void completingDailyCreatesExactlyOneNextPendingTomorrow() {
        TodoItem today = daily("series-1", LocalDate.now());
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(today));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(
                any(), org.mockito.ArgumentMatchers.eq("series-1"),
                org.mockito.ArgumentMatchers.eq(LocalDate.now().plusDays(1)))).thenReturn(false);

        Dtos.TodoResponse r = service.toggle(owner, 1L);

        assertTrue(r.done());
        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository, times(2)).save(captor.capture());
        TodoItem next = captor.getAllValues().get(1);
        assertEquals(LocalDate.now().plusDays(1), next.getDueDate());
        assertEquals(TaskStatus.PENDING, next.getStatus()); // tomorrow is NOT auto-completed
        assertEquals("series-1", next.getSeriesId());
    }

    @Test
    void completingWhenNextAlreadyExistsCreatesNoDuplicate() {
        TodoItem today = daily("series-1", LocalDate.now());
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(today));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // Tomorrow's occurrence is already there (e.g. from an earlier click).
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(any(), any(), any()))
                .thenReturn(true);

        service.toggle(owner, 1L);

        // Only the completed occurrence itself is saved - no duplicate next.
        verify(todoRepository, times(1)).save(any());
    }

    @Test
    void reopenAndCompleteAgainStillCreatesOnlyOneNext() {
        TodoItem today = daily("series-1", LocalDate.now());
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(today));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // First completion: no next yet. After it is created, it exists.
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(any(), any(), any()))
                .thenReturn(false, true);

        service.toggle(owner, 1L); // complete -> creates tomorrow
        service.toggle(owner, 1L); // reopen
        service.toggle(owner, 1L); // complete again -> must NOT duplicate tomorrow

        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository, times(4)).save(captor.capture());
        long nextOccurrences = captor.getAllValues().stream()
                .filter(t -> LocalDate.now().plusDays(1).equals(t.getDueDate())).count();
        assertEquals(1, nextOccurrences);
    }

    @Test
    void completingTomorrowsOccurrenceCreatesDayAfterOnly() {
        TodoItem tomorrow = daily("series-1", LocalDate.now().plusDays(1));
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(tomorrow));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(any(), any(), any()))
                .thenReturn(false);

        service.toggle(owner, 2L);

        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository, times(2)).save(captor.capture());
        TodoItem next = captor.getAllValues().get(1);
        assertEquals(LocalDate.now().plusDays(2), next.getDueDate());
        assertEquals(TaskStatus.PENDING, next.getStatus());
        assertTrue(tomorrow.isDone());
    }

    @Test
    void createAssignsSeriesIdOnlyForRecurringTasks() {
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.create(owner, new Dtos.TodoRequest("Daily task", null, "Study",
                LocalDate.now(), Priority.MEDIUM, null, Recurrence.DAILY, null, null, null));
        service.create(owner, new Dtos.TodoRequest("One-off task", null, "Study",
                LocalDate.now(), Priority.MEDIUM, null, Recurrence.NONE, null, null, null));

        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository, times(2)).save(captor.capture());
        assertTrue(captor.getAllValues().get(0).getSeriesId() != null
                && !captor.getAllValues().get(0).getSeriesId().isBlank());
        assertEquals(null, captor.getAllValues().get(1).getSeriesId());
    }

    @Test
    void remindersSplitOverdueTodayAndUpcoming() {
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(
                item("late", TaskStatus.PENDING, LocalDate.now().minusDays(1)),
                item("today", TaskStatus.IN_PROGRESS, LocalDate.now()),
                item("soon", TaskStatus.PENDING, LocalDate.now().plusDays(3)),
                item("far", TaskStatus.PENDING, LocalDate.now().plusDays(30)),
                item("done late", TaskStatus.COMPLETED, LocalDate.now().minusDays(5))));

        Dtos.RemindersResponse r = service.reminders(owner);

        assertEquals(1, r.overdue().size());
        assertEquals("late", r.overdue().get(0).title());
        assertEquals(1, r.dueToday().size());
        assertEquals(1, r.upcoming().size());
        assertEquals("soon", r.upcoming().get(0).title());
    }

    @Test
    void calendarGroupsByDueDate() {
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(
                item("a", TaskStatus.PENDING, LocalDate.now().plusDays(1)),
                item("b", TaskStatus.PENDING, LocalDate.now().plusDays(1)),
                item("c", TaskStatus.PENDING, LocalDate.now().plusDays(3)),
                item("no date", TaskStatus.PENDING, null)));

        List<Dtos.CalendarDayResponse> days = service.calendar(owner);

        assertEquals(2, days.size());
        assertEquals(2, days.get(0).tasks().size());
        assertEquals(LocalDate.now().plusDays(1), days.get(0).date());
    }

    @Test
    void csvExportHasHeaderAndRows() {
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(
                item("Write, report", TaskStatus.PENDING, LocalDate.now())));

        String csv = service.exportCsv(owner);

        assertTrue(csv.startsWith("ID,Title,Description"));
        assertTrue(csv.contains("\"Write, report\"")); // comma forces quoting
    }

    @Test
    void otherUsersTaskIsNotFound() {
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.toggle(owner, 99L));
    }

    /* ---------------- steps ---------------- */

    private TodoItem namazTask() {
        TodoItem t = new TodoItem("Namaz", null, "Personal", LocalDate.now(),
                Priority.HIGH, owner);
        t.setRecurrence(Recurrence.DAILY);
        t.setSeriesId("series-namaz");
        String[][] prayers = {{"Fajr", "05:00"}, {"Dhuhr", "13:00"}, {"Asr", "16:30"},
                {"Maghrib", "18:00"}, {"Isha", "20:00"}};
        for (int i = 0; i < prayers.length; i++) {
            com.nova.todomanager.model.Step step = new com.nova.todomanager.model.Step(
                    prayers[i][0], java.time.LocalTime.parse(prayers[i][1]), i, t);
            step.setId(100L + i);
            t.getSteps().add(step);
        }
        return t;
    }

    @Test
    void createWithStepsStoresThemAndReportsProgress() {
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.TodoResponse r = service.create(owner, new Dtos.TodoRequest(
                "Namaz", null, "Personal", LocalDate.now(), Priority.HIGH, null,
                Recurrence.DAILY, null,
                List.of(new com.nova.todomanager.dto.StepRequest(null, "Fajr", "05:00", null),
                        new com.nova.todomanager.dto.StepRequest(null, "Dhuhr", "13:00", null),
                        new com.nova.todomanager.dto.StepRequest(null, "Isha", "20:00", null)), null));

        assertEquals(3, r.stepsTotal());
        assertEquals(0, r.stepsDone());
        assertEquals("Fajr", r.steps().get(0).title());
        assertEquals("05:00", r.steps().get(0).time());
        assertEquals(TaskStatus.PENDING, r.status());
    }

    @Test
    void createStoresReminderAndResponseExposesIt() {
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        java.time.LocalDateTime at = java.time.LocalDateTime.now().plusHours(2);

        Dtos.TodoResponse r = service.create(owner, new Dtos.TodoRequest(
                "Call sir", null, "Study", LocalDate.now(), Priority.HIGH, null,
                Recurrence.NONE, null, null, at));

        assertEquals(at, r.reminderAt());
        assertEquals(false, r.reminderNotified());
    }

    @Test
    void changingReminderAtRearmsItKeepingSameMomentDoesNot() {
        TodoItem t = item("Call sir", TaskStatus.PENDING, LocalDate.now());
        java.time.LocalDateTime first = java.time.LocalDateTime.now().plusHours(1);
        t.setReminderAt(first);
        t.setReminderNotified(true); // already fired once
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // Same moment: stays notified.
        Dtos.TodoResponse same = service.update(owner, 1L, new Dtos.TodoRequest(
                "Call sir", null, "Study", LocalDate.now(), Priority.HIGH, null,
                Recurrence.NONE, null, null, first));
        assertEquals(true, same.reminderNotified());

        // New moment: re-armed for the scheduler.
        java.time.LocalDateTime second = first.plusHours(3);
        Dtos.TodoResponse moved = service.update(owner, 1L, new Dtos.TodoRequest(
                "Call sir", null, "Study", LocalDate.now(), Priority.HIGH, null,
                Recurrence.NONE, null, null, second));
        assertEquals(second, moved.reminderAt());
        assertEquals(false, moved.reminderNotified());
    }

    @Test
    void checkingSomeStepsMarksInProgressCheckingAllCompletes() {
        TodoItem t = namazTask();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.TodoResponse after1 = service.toggleStep(owner, 1L, 100L);
        assertEquals(1, after1.stepsDone());
        assertEquals(TaskStatus.IN_PROGRESS, after1.status());

        service.toggleStep(owner, 1L, 101L);
        service.toggleStep(owner, 1L, 102L);
        service.toggleStep(owner, 1L, 103L);
        Dtos.TodoResponse after5 = service.toggleStep(owner, 1L, 104L);
        assertEquals(5, after5.stepsDone());
        assertEquals(TaskStatus.COMPLETED, after5.status());
        assertTrue(after5.done());
    }

    @Test
    void allStepsDoneCreatesNextDayWithStepsReset() {
        TodoItem t = namazTask();
        t.getSteps().forEach(s -> s.setDone(true));
        t.getSteps().get(4).setDone(false);
        t.syncStatusWithSteps();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(any(), any(), any()))
                .thenReturn(false);

        service.toggleStep(owner, 1L, 104L);

        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository, times(2)).save(captor.capture());
        TodoItem next = captor.getAllValues().get(1);
        assertEquals(LocalDate.now().plusDays(1), next.getDueDate());
        assertEquals(TaskStatus.PENDING, next.getStatus());
        assertEquals(5, next.stepsTotal());
        assertEquals(0, next.stepsDone());
        assertEquals("Fajr", next.getSteps().get(0).getTitle());
        assertEquals(java.time.LocalTime.of(5, 0), next.getSteps().get(0).getTimeOfDay());
    }

    @Test
    void uncheckingStepReopensCompletedTask() {
        TodoItem t = namazTask();
        t.getSteps().forEach(s -> s.setDone(true));
        t.syncStatusWithSteps();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.TodoResponse r = service.toggleStep(owner, 1L, 102L);

        assertEquals(4, r.stepsDone());
        assertEquals(TaskStatus.IN_PROGRESS, r.status());
    }

    @Test
    void recheckingAfterUncheckDoesNotDuplicateNextDay() {
        TodoItem t = namazTask();
        t.getSteps().forEach(s -> s.setDone(true));
        t.getSteps().get(4).setDone(false);
        t.syncStatusWithSteps();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // First completion: tomorrow does not exist yet. Second: it does.
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(any(), any(), any()))
                .thenReturn(false, true);

        service.toggleStep(owner, 1L, 104L); // completes -> creates tomorrow
        service.toggleStep(owner, 1L, 104L); // uncheck -> reopen
        service.toggleStep(owner, 1L, 104L); // recheck -> completes again

        // 3 saves of the task itself + exactly 1 next occurrence.
        verify(todoRepository, times(4)).save(any());
    }

    @Test
    void taskToggleChecksAndUnchecksAllSteps() {
        TodoItem t = namazTask();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(todoRepository.existsByOwnerIdAndSeriesIdAndDueDate(any(), any(), any()))
                .thenReturn(false);

        Dtos.TodoResponse done = service.toggle(owner, 1L);
        assertEquals(5, done.stepsDone());
        assertTrue(done.done());

        Dtos.TodoResponse reopened = service.toggle(owner, 1L);
        assertEquals(0, reopened.stepsDone());
        assertEquals(TaskStatus.PENDING, reopened.status());
    }

    @Test
    void stepCrudAddEditDelete() {
        TodoItem t = namazTask();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Dtos.TodoResponse added = service.addStep(owner, 1L,
                new com.nova.todomanager.dto.StepRequest(null, "Tahajjud", "04:00", null));
        assertEquals(6, added.stepsTotal());

        Dtos.TodoResponse edited = service.updateStep(owner, 1L, 100L,
                new com.nova.todomanager.dto.StepRequest(null, "Fajr (early)", "04:45", null));
        // Steps display in time order: Tahajjud 04:00 first, then Fajr 04:45.
        assertEquals("Tahajjud", edited.steps().get(0).title());
        assertEquals("Fajr (early)", edited.steps().get(1).title());
        assertEquals("04:45", edited.steps().get(1).time());

        Dtos.TodoResponse removed = service.deleteStep(owner, 1L, 104L);
        assertEquals(5, removed.stepsTotal());
    }

    @Test
    void unknownStepIsNotFound() {
        TodoItem t = namazTask();
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.of(t));
        assertThrows(NotFoundException.class, () -> service.toggleStep(owner, 1L, 999L));
    }

    @Test
    void otherUsersStepIsNotFound() {
        when(todoRepository.findByIdAndOwnerId(any(), any())).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.toggleStep(owner, 1L, 100L));
    }

    @Test
    void remindersListTodaysPendingStepsInTimeOrder() {
        TodoItem t = namazTask();
        t.getSteps().get(0).setDone(true);
        t.getSteps().get(1).setDone(true);
        t.syncStatusWithSteps();
        when(todoRepository.findByOwnerIdOrderByIdDesc(any())).thenReturn(List.of(t));

        Dtos.RemindersResponse r = service.reminders(owner);

        assertEquals(3, r.todaySteps().size());
        assertEquals("Asr", r.todaySteps().get(0).stepTitle());
        assertEquals("16:30", r.todaySteps().get(0).time());
        assertEquals("Isha", r.todaySteps().get(2).stepTitle());
        assertEquals("Namaz", r.todaySteps().get(0).taskTitle());
    }
}
