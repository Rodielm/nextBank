package com.nextbank.account.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Internal command issued by the Transfer Service. {@code transferId} is the idempotency key and
 * {@code initiatedBy} the end user on whose behalf it acts: the ledger checks that user owns the source account.
 */
public record TransferLedgerRequest(
        @NotNull UUID transferId,
        @NotNull UUID initiatedBy,
        @NotNull UUID fromAccountId,
        @NotNull UUID toAccountId,
        @NotNull @Valid MoneyDto amount) {}
