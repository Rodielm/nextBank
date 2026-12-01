package com.nextbank.notification.application.port;

import java.util.function.Supplier;

/** Runs the work in ONE database transaction, keeping the application layer free of Spring. */
public interface TransactionRunner {

    <T> T inTransaction(Supplier<T> work);
}
