package com.nextbank.transfer.application;

import com.nextbank.transfer.domain.Transfer;

/** {@code created} is false when the same request had already been accepted (an idempotent replay). */
public record InitiationResult(Transfer transfer, boolean created) {}
