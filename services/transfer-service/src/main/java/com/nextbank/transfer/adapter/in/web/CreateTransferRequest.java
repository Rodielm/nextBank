package com.nextbank.transfer.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateTransferRequest(@NotNull UUID fromAccountId, @NotNull UUID toAccountId,
        @NotNull @Valid MoneyDto amount) {}
