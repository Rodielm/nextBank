package com.nextbank.transfer.application.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Security-relevant events on a dedicated logger ("nextbank.audit"). Identifiers only: never tokens or balances. */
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
