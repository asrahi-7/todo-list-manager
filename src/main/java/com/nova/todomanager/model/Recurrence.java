package com.nova.todomanager.model;

import java.time.LocalDate;

/**
 * How often a task repeats. When a recurring task is completed, the
 * service creates the next occurrence using {@link #nextDate(LocalDate)}.
 * Each enum constant overrides nextDate differently - polymorphism
 * inside an enum (abstract method + per-constant implementation).
 */
public enum Recurrence {
    NONE {
        @Override
        public LocalDate nextDate(LocalDate from) {
            return from;
        }
    },
    DAILY {
        @Override
        public LocalDate nextDate(LocalDate from) {
            return from.plusDays(1);
        }
    },
    WEEKLY {
        @Override
        public LocalDate nextDate(LocalDate from) {
            return from.plusWeeks(1);
        }
    },
    MONTHLY {
        @Override
        public LocalDate nextDate(LocalDate from) {
            return from.plusMonths(1);
        }
    };

    /** The due date of the next occurrence after {@code from}. */
    public abstract LocalDate nextDate(LocalDate from);
}
