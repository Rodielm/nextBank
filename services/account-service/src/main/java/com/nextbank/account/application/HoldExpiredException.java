package com.nextbank.account.application;

import java.util.UUID;

/** Settlement is refused after expiry: the funds may already be spendable again. The caller must release. */
public class HoldExpiredException extends RuntimeException {
    public HoldExpiredException(UUID transferId) {
        super("The hold of transfer " + transferId + " has expired");
    }
}
