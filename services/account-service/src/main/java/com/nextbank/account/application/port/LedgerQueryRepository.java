package com.nextbank.account.application.port;

import com.nextbank.account.application.EntryCursor;
import com.nextbank.account.application.EntryPage;
import com.nextbank.account.domain.AccountId;

/** Outbound port for ledger reads. Keyset pagination: stable and O(page) however large the ledger grows. */
public interface LedgerQueryRepository {

    EntryPage findEntries(AccountId accountId, EntryCursor after, int limit);
}
