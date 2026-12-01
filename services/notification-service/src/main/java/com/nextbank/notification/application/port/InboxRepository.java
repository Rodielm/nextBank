package com.nextbank.notification.application.port;

import java.time.Instant;
import java.util.UUID;

public interface InboxRepository {

    /** @return true if this event was NOT seen before (and is now recorded); false for a duplicate */
    boolean recordIfNew(UUID eventId, Instant now);
}
