package com.nextbank.transfer.domain;

/**
 * Where a risk-reviewed transfer is in its saga (ADR-0013). Persisted, so a crash resumes from the last step that
 * was recorded. Every step is idempotent, so repeating the step that was in flight is always safe.
 *
 * <pre>RESERVE -> ASSESS -> SETTLE -> (COMPLETED)
 *    \            \          \
 *     \            +--------+-> RELEASE -> (FAILED with the recorded reason)</pre>
 * A transfer that took the plain path has no step at all.
 */
public enum SagaStep {
    /** Set the money aside on the source account. */
    RESERVE,
    /** Ask the risk service for a decision. */
    ASSESS,
    /** Approved: move the held money. */
    SETTLE,
    /** Compensation: give the held money back, then fail the transfer with the reason recorded in advance. */
    RELEASE
}
