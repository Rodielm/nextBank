package com.nextbank.bench.locking;

/** The attempt lost a race and was rolled back; running it again is safe. */
final class RetryableConflict extends Exception {

    enum Kind { OPTIMISTIC_VERSION, DEADLOCK, SERIALIZATION, LOCK_TIMEOUT }

    private final Kind kind;

    RetryableConflict(Kind kind) {
        super(kind.name(), null, false, false); // no stack trace: conflicts are frequent and expected
        this.kind = kind;
    }

    Kind kind() {
        return kind;
    }
}
