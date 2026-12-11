package com.nova.todomanager.exception;

import org.springframework.http.HttpStatus;

/** Thrown when a normal user tries an admin-only action. */
public class ForbiddenException extends ApiException {
    public ForbiddenException(String message) {
        super(HttpStatus.FORBIDDEN, message);
    }
}
