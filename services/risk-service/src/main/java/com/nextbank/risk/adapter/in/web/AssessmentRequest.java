package com.nextbank.risk.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Internal command from the Transfer Service. {@code transferId} is the idempotency key. */
public record AssessmentRequest(
        @NotNull UUID transferId,
        @NotNull UUID initiatedBy,
        @NotNull UUID fromAccountId,
        @NotNull UUID toAccountId,
        @NotNull @Valid MoneyDto amount) {}
