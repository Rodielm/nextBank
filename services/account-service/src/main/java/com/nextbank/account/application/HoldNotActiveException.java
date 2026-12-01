package com.nextbank.account.application;

import java.util.UUID;

/** The hold was already resolved the other way (e.g. settling a released hold, or releasing a settled one). */
public class HoldNotActiveException extends RuntimeException {
    public HoldNotActiveException(UUID transferId, String status) {
        super("The hold of transfer " + transferId + " is " + status);
    }
}
