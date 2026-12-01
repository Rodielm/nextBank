package com.nextbank.account.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Internal command from the Transfer Service: set money aside for {@code transferId} (the idempotency key). */
public record HoldRequest(
        @NotNull UUID transferId,
        @NotNull UUID initiatedBy,
        @NotNull UUID fromAccountId,
        @NotNull UUID toAccountId,
        @NotNull @Valid MoneyDto amount) {}
