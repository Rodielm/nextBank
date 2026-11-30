package com.nextbank.account.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Internal command issued by the Transfer Service. {@code transferId} is the idempotency key. */
public record TransferLedgerRequest(
        @NotNull UUID transferId,
        @NotNull UUID fromAccountId,
        @NotNull UUID toAccountId,
        @NotNull @Valid MoneyDto amount) {}
