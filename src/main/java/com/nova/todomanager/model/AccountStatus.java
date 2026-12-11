package com.nova.todomanager.model;

/**
 * Life-cycle of a user account:
 *  PENDING  - self-registered, waiting for an admin to approve
 *  ACTIVE   - approved (or created by an admin); can log in
 *  REJECTED - an admin refused the registration; cannot log in
 *  DISABLED - an admin switched the account off; cannot log in
 *
 * The enum carries its own behaviour (canLogin / loginBlockMessage),
 * a small example of putting logic inside an enum instead of
 * scattering if-else checks across the services.
 */
public enum AccountStatus {
    PENDING,
    ACTIVE,
    REJECTED,
    DISABLED;

    /** Only ACTIVE accounts may use the system. */
    public boolean canLogin() {
        return this == ACTIVE;
    }

    /** Friendly message shown when a non-active account tries to log in. */
    public String loginBlockMessage() {
        return switch (this) {
            case PENDING -> "Your account is waiting for admin approval. Please try again later.";
            case REJECTED -> "Your account was not approved. Please contact the admin.";
            case DISABLED -> "This account is disabled. Please contact the admin.";
            case ACTIVE -> "";
        };
    }
}
