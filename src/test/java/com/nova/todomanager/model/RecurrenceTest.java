package com.nova.todomanager.model;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The Recurrence enum computes next dates polymorphically. */
class RecurrenceTest {

    private final LocalDate base = LocalDate.of(2026, 12, 11);

    @Test
    void dailyAddsOneDay() {
        assertEquals(base.plusDays(1), Recurrence.DAILY.nextDate(base));
    }

    @Test
    void weeklyAddsOneWeek() {
        assertEquals(base.plusWeeks(1), Recurrence.WEEKLY.nextDate(base));
    }

    @Test
    void monthlyAddsOneMonth() {
        assertEquals(base.plusMonths(1), Recurrence.MONTHLY.nextDate(base));
    }

    @Test
    void noneKeepsSameDate() {
        assertEquals(base, Recurrence.NONE.nextDate(base));
    }

    @Test
    void nextOccurrenceCopiesTaskWithNextDate() {
        AppUser owner = new AppUser("rahi", "hash", "Rahi", Role.USER);
        TodoItem t = new TodoItem("Weekly revision", "notes", "Study", base, Priority.MEDIUM, owner);
        t.setRecurrence(Recurrence.WEEKLY);
        t.setStatus(TaskStatus.COMPLETED);

        TodoItem next = t.nextOccurrence();

        assertEquals("Weekly revision", next.getTitle());
        assertEquals(base.plusWeeks(1), next.getDueDate());
        assertEquals(TaskStatus.PENDING, next.getStatus());
    }

    @Test
    void nonRecurringTaskHasNoNextOccurrence() {
        AppUser owner = new AppUser("rahi", "hash", "Rahi", Role.USER);
        TodoItem t = new TodoItem("One-off", null, "General", base, Priority.LOW, owner);
        assertNull(t.nextOccurrence());
    }

    @Test
    void accountStatusMessages() {
        assertEquals(false, AccountStatus.PENDING.canLogin());
        assertEquals(true, AccountStatus.ACTIVE.canLogin());
        assertEquals("Your account is waiting for admin approval. Please try again later.",
                AccountStatus.PENDING.loginBlockMessage());
        assertEquals("Your account was not approved. Please contact the admin.",
                AccountStatus.REJECTED.loginBlockMessage());
    }
}
