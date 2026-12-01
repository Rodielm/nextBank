package com.nextbank.notification.domain;

/** The message is not a valid event of a version we understand. Retrying cannot help: it is a poison message. */
public class MalformedEventException extends RuntimeException {
    public MalformedEventException(String message, Throwable cause) {
        super(message, cause);
    }

    public MalformedEventException(String message) {
        super(message, null);
    }
}
