package com.nextbank.account.application;

import com.nextbank.account.domain.FundHold;

/** The hold after a command; {@code replayed} is true when the command had already been applied earlier. */
public record HoldResult(FundHold hold, boolean replayed) {}
