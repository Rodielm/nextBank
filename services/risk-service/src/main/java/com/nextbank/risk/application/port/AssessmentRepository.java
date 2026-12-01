package com.nextbank.risk.application.port;

import com.nextbank.risk.domain.Assessment;
import com.nextbank.risk.domain.Money;
import java.time.Instant;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

public interface AssessmentRepository {

    /**
     * Serialises concurrent assessments of ONE initiator until the surrounding transaction ends, so the velocity
     * and daily rules count exactly (two parallel requests cannot both see "4 of 5"). Held in the database, so it
     * also works across replicas; different initiators never wait for each other.
     */
    void lockInitiator(UUID initiatedBy);

    Optional<Assessment> find(UUID transferId);

    void insert(Assessment assessment);

    int countApprovedSince(UUID initiatedBy, Instant since);

    Money sumApprovedSince(UUID initiatedBy, Instant since, Currency currency);
}
