package com.nextbank.notification.application;

public enum ProcessingResult {
    PROCESSED,
    /** Seen before (at-least-once delivery): nothing was done again. */
    DUPLICATE,
    IGNORED
}
