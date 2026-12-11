package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.LocalTime;

/**
 * One step (subtask) of a {@link TodoItem} — for example one prayer
 * of a "Namaz" task (Fajr, Dhuhr, Asr, Maghrib, Isha), or one stage
 * of a step-by-step job. Each step is checked independently and may
 * carry a time of day. Steps belong to their task (composition):
 * deleting the task deletes its steps, and a recurring task's next
 * occurrence gets fresh copies of the steps, all unchecked.
 */
@Entity
@Table(name = "task_steps")
public class Step extends BaseEntity {

    @Column(nullable = false, length = 200)
    private String title;

    /** Optional time of day, e.g. 05:00 for Fajr. Null = no fixed time. */
    private LocalTime timeOfDay;

    @Column(nullable = false)
    private boolean done;

    /** Display order inside the task (steps with times sort by time first). */
    @Column(nullable = false)
    private int sortOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "todo_id", nullable = false)
    private TodoItem task;

    public Step() {
    }

    public Step(String title, LocalTime timeOfDay, int sortOrder, TodoItem task) {
        this.title = title;
        this.timeOfDay = timeOfDay;
        this.sortOrder = sortOrder;
        this.task = task;
        this.done = false;
    }

    /** A fresh unchecked copy for the next occurrence of a recurring task. */
    public Step copyFor(TodoItem newTask) {
        return new Step(title, timeOfDay, sortOrder, newTask);
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public LocalTime getTimeOfDay() {
        return timeOfDay;
    }

    public void setTimeOfDay(LocalTime timeOfDay) {
        this.timeOfDay = timeOfDay;
    }

    public boolean isDone() {
        return done;
    }

    public void setDone(boolean done) {
        this.done = done;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public TodoItem getTask() {
        return task;
    }

    public void setTask(TodoItem task) {
        this.task = task;
    }
}
