package com.nextbank.risk.domain;

/** The outcome of the rules: approved (no reason) or rejected with exactly one reason. */
public record Verdict(Decision decision, ReasonCode reason) {

    public Verdict {
        if ((decision == Decision.REJECTED) != (reason != null)) {
            throw new IllegalArgumentException("A rejection needs a reason and an approval must not have one");
        }
    }

    public static Verdict approved() {
        return new Verdict(Decision.APPROVED, null);
    }

    public static Verdict rejected(ReasonCode reason) {
        return new Verdict(Decision.REJECTED, reason);
    }
}
