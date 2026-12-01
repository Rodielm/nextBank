package com.nextbank.bench.locking;

/** The definitive result of one attempt that did not need a retry. */
enum Outcome {
    COMMITTED,
    /** The source did not have enough available money: nothing was written (a correct business answer). */
    INSUFFICIENT_FUNDS
}
