package com.nextbank.transfer.application.port;

import java.util.function.Supplier;

/**
 * Runs the given work in ONE database transaction. It lets the framework-free application layer make
 * "record the outcome" and "store the event" atomic without depending on Spring.
 */
public interface TransactionRunner {

    <T> T inTransaction(Supplier<T> work);
}
