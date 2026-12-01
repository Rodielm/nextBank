package com.nextbank.notification.domain;

import java.util.UUID;

/**
 * We cannot yet tell who owns an account, typically because the AccountOpened event is still in flight
 * (events are unordered). It is retryable: the message goes back to the queue and is tried again later.
 */
public class RecipientUnknownException extends RuntimeException {
    public RecipientUnknownException(UUID accountId) {
        super("Owner of account " + accountId + " is not known yet");
    }
}
