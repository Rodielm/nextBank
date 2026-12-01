package com.nextbank.risk.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A recorded decision about one transfer. Immutable: asking again returns this, it is never recomputed. */
public record Assessment(UUID transferId, UUID initiatedBy, UUID fromAccountId, UUID toAccountId, Money amount,
        Verdict verdict, Instant assessedAt) {

    public Assessment {
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(initiatedBy, "initiatedBy");
        Objects.requireNonNull(fromAccountId, "fromAccountId");
        Objects.requireNonNull(toAccountId, "toAccountId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(verdict, "verdict");
        Objects.requireNonNull(assessedAt, "assessedAt");
    }

    /** True when a repeated request describes exactly the transfer that was assessed. */
    public boolean sameRequest(UUID by, UUID from, UUID to, Money money) {
        return initiatedBy.equals(by) && fromAccountId.equals(from) && toAccountId.equals(to) && amount.equals(money);
    }
}
