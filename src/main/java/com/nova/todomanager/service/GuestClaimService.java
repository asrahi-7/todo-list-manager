package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;

/**
 * Guest mode: visitors can use the app without an account; their
 * tasks/notes/tags live in the browser. When they log in, the front
 * end sends that guest data here once and it is imported under their
 * account ("claim"), so nothing they typed as a guest is lost.
 */
public interface GuestClaimService {

    /**
     * Imports guest tags, todos and notes under the given user.
     * Tags are de-duplicated by name (case-insensitive): a guest tag
     * whose name already exists for this user reuses the existing tag.
     * Todo fields (due date, priority, status, recurrence, category,
     * description) are preserved. Everything is owner-scoped, so a
     * claim can only ever write into the caller's own account.
     */
    Dtos.GuestClaimResponse claim(AppUser owner, Dtos.GuestClaimRequest request);
}
