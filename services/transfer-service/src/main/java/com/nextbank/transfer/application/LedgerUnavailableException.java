package com.nextbank.transfer.application;

/**
 * The ledger could not give a definitive answer (timeout, connection error, 5xx, circuit open). The outcome
 * is UNKNOWN: the ledger may even have committed. The only safe reaction is to retry the idempotent command.
 */
public class LedgerUnavailableException extends DependencyUnavailableException {
    public LedgerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
