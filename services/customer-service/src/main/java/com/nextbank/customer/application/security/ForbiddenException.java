package com.nextbank.customer.application.security;

/** The caller is authenticated but not allowed to do this. Maps to HTTP 403. */
public class ForbiddenException extends RuntimeException {
    public ForbiddenException(String message) {
        super(message);
    }
}
