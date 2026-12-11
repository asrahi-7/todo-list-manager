package com.nova.todomanager.exception;

import org.springframework.http.HttpStatus;

/** Thrown when a task/note/user does not exist (or belongs to someone else). */
public class NotFoundException extends ApiException {
    public NotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, message);
    }
}
