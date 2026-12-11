package com.nova.todomanager.service;

import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.TodoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for the background reminder scheduler (repositories mocked). */
@ExtendWith(MockitoExtension.class)
class ReminderSchedulerTest {

    @Mock
    private TodoRepository todoRepository;

    @Mock
    private ActivityService activityService;

    private ReminderScheduler scheduler;
    private AppUser owner;

    @BeforeEach
    void setUp() {
        scheduler = new ReminderScheduler(todoRepository, activityService);
        owner = new AppUser("rahi", "hash", "Rahi", Role.USER);
        setId(owner, 7L);
    }

    private void setId(Object entity, Long id) {
        try {
            var field = com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private TodoItem task(String title, TaskStatus status, LocalDateTime reminderAt) {
        TodoItem t = new TodoItem(title, null, "Study", LocalDate.now(), Priority.HIGH, owner);
        t.setStatus(status);
        t.setReminderAt(reminderAt);
        return t;
    }

    @Test
    void dueReminderIsMarkedNotifiedSavedAndLogged() {
        TodoItem due = task("Revise OOP", TaskStatus.PENDING,
                LocalDateTime.now().minusMinutes(5));
        when(todoRepository
                .findByReminderAtLessThanEqualAndReminderNotifiedFalseAndStatusNot(
                        any(LocalDateTime.class), eq(TaskStatus.COMPLETED)))
                .thenReturn(List.of(due));

        scheduler.scanDueReminders();

        assertTrue(due.isReminderNotified());
        verify(todoRepository).save(due);
        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(activityService).log(eq(owner), eq(ActivityAction.REMINDER_FIRED),
                details.capture());
        assertEquals("Reminder: Revise OOP", details.getValue());
    }

    @Test
    void scanExcludesCompletedTasksInTheQuery() {
        when(todoRepository
                .findByReminderAtLessThanEqualAndReminderNotifiedFalseAndStatusNot(
                        any(LocalDateTime.class), eq(TaskStatus.COMPLETED)))
                .thenReturn(List.of());

        scheduler.scanDueReminders();

        // The exclusion happens in the query itself: the scheduler
        // asks for everything due EXCEPT completed tasks.
        verify(todoRepository)
                .findByReminderAtLessThanEqualAndReminderNotifiedFalseAndStatusNot(
                        any(LocalDateTime.class), eq(TaskStatus.COMPLETED));
        verify(todoRepository, never()).save(any());
        verify(activityService, never()).log(any(), any(), any());
    }

    @Test
    void futureReminderIsUntouched() {
        TodoItem future = task("Tomorrow task", TaskStatus.PENDING,
                LocalDateTime.now().plusHours(3));
        // The due-query only returns reminders whose moment has
        // come, so a future reminder never reaches the scheduler.
        when(todoRepository
                .findByReminderAtLessThanEqualAndReminderNotifiedFalseAndStatusNot(
                        any(LocalDateTime.class), eq(TaskStatus.COMPLETED)))
                .thenReturn(List.of());

        scheduler.scanDueReminders();

        assertFalse(future.isReminderNotified());
        verify(todoRepository, never()).save(any());
        verify(activityService, never()).log(any(), any(), any());
    }

    @Test
    void alreadyNotifiedReminderDoesNotFireTwice() {
        TodoItem fired = task("Old reminder", TaskStatus.PENDING,
                LocalDateTime.now().minusHours(1));
        fired.setReminderNotified(true);
        when(todoRepository
                .findByReminderAtLessThanEqualAndReminderNotifiedFalseAndStatusNot(
                        any(LocalDateTime.class), eq(TaskStatus.COMPLETED)))
                .thenReturn(List.of());

        scheduler.scanDueReminders();

        verify(activityService, never()).log(any(), any(), any());
    }
}
