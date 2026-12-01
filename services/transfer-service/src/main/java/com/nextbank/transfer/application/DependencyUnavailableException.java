package com.nextbank.transfer.application;

/**
 * A downstream service gave no DEFINITIVE answer (timeout, connection error, 5xx, open circuit, token trouble).
 * The outcome is UNKNOWN, so the only safe reaction is to retry the idempotent command later.
 */
public class DependencyUnavailableException extends RuntimeException {
    public DependencyUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
