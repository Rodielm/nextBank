package com.nextbank.risk.application;

import java.util.UUID;

public class AssessmentNotFoundException extends RuntimeException {
    public AssessmentNotFoundException(UUID transferId) {
        super("No assessment exists for transfer " + transferId);
    }
}
