package com.nextbank.account.application;

import com.nextbank.account.domain.FundHold;
import java.util.UUID;

/**
 * The hold after a command; {@code replayed} is true when the command had already been applied earlier.
 * {@code ledgerTransactionId} is the journal transaction that moved the money, present only for a SETTLED hold.
 */
public record HoldResult(FundHold hold, boolean replayed, UUID ledgerTransactionId) {}
