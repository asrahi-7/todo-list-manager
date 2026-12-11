package com.nova.todomanager.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * One row of the activity (audit) log: who did what, and when.
 * The timestamp comes from {@link BaseEntity#getCreatedAt()}.
 * Users see their own activity; admins see everyone's.
 */
@Entity
@Table(name = "activity_logs")
public class ActivityLog extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "actor_id", nullable = false)
    private AppUser actor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ActivityAction action;

    /** Human-readable detail, e.g. "Completed task 'Revise Java Collections'". */
    @Column(length = 500)
    private String details;

    public ActivityLog() {
    }

    public ActivityLog(AppUser actor, ActivityAction action, String details) {
        this.actor = actor;
        this.action = action;
        this.details = details;
    }

    public AppUser getActor() {
        return actor;
    }

    public void setActor(AppUser actor) {
        this.actor = actor;
    }

    public ActivityAction getAction() {
        return action;
    }

    public void setAction(ActivityAction action) {
        this.action = action;
    }

    public String getDetails() {
        return details;
    }

    public void setDetails(String details) {
        this.details = details;
    }
}
