package com.nextbank.transfer.application;

/** The risk service gave no definitive answer. Assessments are idempotent by transfer id, so retrying is safe. */
public class RiskUnavailableException extends DependencyUnavailableException {
    public RiskUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
