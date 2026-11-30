package com.nextbank.transfer.application;

import com.nextbank.transfer.domain.Transfer;
import java.util.UUID;

/** A transfer leased to one worker. Only the holder of {@code token} may record its outcome. */
public record ClaimedTransfer(Transfer transfer, UUID token, int attempts, String correlationId) {}
