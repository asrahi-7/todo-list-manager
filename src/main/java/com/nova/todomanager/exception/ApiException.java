package com.nova.todomanager.exception;

import org.springframework.http.HttpStatus;

/**
 * Base class for our own exceptions. Subclasses below override
 * getStatus() — a small, clear example of polymorphism.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
