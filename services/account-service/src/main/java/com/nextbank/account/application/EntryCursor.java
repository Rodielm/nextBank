package com.nextbank.account.application;

import java.time.Instant;
import java.util.UUID;

/** Keyset position: the (createdAt, entryId) of the last entry already returned. */
public record EntryCursor(Instant createdAt, UUID entryId) {}
