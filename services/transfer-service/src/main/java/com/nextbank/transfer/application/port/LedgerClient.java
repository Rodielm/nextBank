package com.nextbank.transfer.application.port;

import com.nextbank.transfer.application.LedgerOutcome;
import com.nextbank.transfer.application.LedgerUnavailableException;
import com.nextbank.transfer.domain.Transfer;

/** Outbound port to the Account context. Idempotent by transfer id: calling it twice is always safe. */
public interface LedgerClient {

    /** @throws LedgerUnavailableException when no definitive answer could be obtained */
    LedgerOutcome execute(Transfer transfer);
}
