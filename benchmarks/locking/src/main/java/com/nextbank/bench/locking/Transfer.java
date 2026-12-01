package com.nextbank.bench.locking;

import java.math.BigDecimal;
import java.util.UUID;

/** One transfer to execute. {@code reference} plays the role of the production idempotency reference. */
record Transfer(UUID reference, UUID from, UUID to, BigDecimal amount) {}
