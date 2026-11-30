package com.nextbank.account.application;

import com.nextbank.account.domain.JournalTransaction;

/** Outcome of posting a journal transaction. {@code replayed} is true when the reference already existed. */
public record PostingResult(JournalTransaction transaction, boolean replayed) {}
