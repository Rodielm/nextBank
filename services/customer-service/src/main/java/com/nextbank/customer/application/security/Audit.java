package com.nextbank.customer.application.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Security-relevant events on a dedicated logger ("nextbank.audit") so they can be routed, retained and
 * alerted on separately from application logs. Only identifiers are recorded: never tokens, never balances.
 */
public final class Audit {

    private static final Logger LOG = LoggerFactory.getLogger("nextbank.audit");

    private Audit() {}

    public static void allowed(Caller caller, String action, String resource) {
        LOG.info("audit outcome=ALLOWED action={} subject={} roles={} resource={}", action, caller.subject(), caller.roles(), resource);
    }

    public static void denied(Caller caller, String action, String resource) {
        LOG.warn("audit outcome=DENIED action={} subject={} roles={} resource={}", action, caller.subject(), caller.roles(), resource);
    }
}
