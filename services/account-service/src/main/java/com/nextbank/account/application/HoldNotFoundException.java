package com.nextbank.account.application;

import java.util.UUID;

public class HoldNotFoundException extends RuntimeException {
    public HoldNotFoundException(UUID transferId) {
        super("No fund hold exists for transfer " + transferId);
    }
}
