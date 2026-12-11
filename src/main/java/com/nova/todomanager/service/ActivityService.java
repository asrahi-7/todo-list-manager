package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;

import java.util.List;

/**
 * Writes and reads the activity (audit) log. Every important action
 * (login, task completed, user approved, ...) leaves one row, so a
 * user can review their own history and an admin can review the
 * whole system's recent activity.
 */
public interface ActivityService {

    /** Records one event. Never throws into the caller's flow. */
    void log(AppUser actor, ActivityAction action, String details);

    /** The actor's own recent events, newest first. */
    List<Dtos.ActivityResponse> recentForUser(AppUser user, int limit);

    /** Recent events of every user (admin view), newest first. */
    List<Dtos.ActivityResponse> recentAll(int limit);
}
