package com.nextbank.transfer.application;

import com.nextbank.transfer.domain.Money;
import java.util.UUID;

/** {@code correlationId} is the trace id of the originating request (nullable). */
public record TransferCommand(UUID fromAccountId, UUID toAccountId, Money amount, String correlationId) {}
