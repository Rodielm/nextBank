package com.nextbank.transfer.application;

import java.time.Instant;
import java.util.UUID;

/** Position in the newest-first listing: the last transfer of the previous page. The id breaks ties of equal times. */
public record TransferCursor(Instant createdAt, UUID id) {}
