package com.nova.todomanager.exception;

import org.springframework.http.HttpStatus;

/** Thrown when login fails or no valid token is supplied. */
public class UnauthorizedException extends ApiException {
    public UnauthorizedException(String message) {
        super(HttpStatus.UNAUTHORIZED, message);
    }
}
