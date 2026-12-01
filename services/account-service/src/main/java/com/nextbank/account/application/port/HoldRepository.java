package com.nextbank.account.application.port;

import com.nextbank.account.domain.FundHold;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HoldRepository {

    /** @return true if inserted, false if a hold for that transfer already exists */
    boolean insertIfAbsent(FundHold hold);

    Optional<FundHold> find(UUID transferId);

    /** Loads with a row lock. Always take the account locks BEFORE this one (see HoldService). */
    Optional<FundHold> findForUpdate(UUID transferId);

    /** Persists the resolution (status and time) of a hold. */
    void saveResolution(FundHold hold);

    /** Transfer ids of HELD holds that expired at or before {@code now}, oldest first. */
    List<UUID> findExpired(Instant now, int limit);
}
