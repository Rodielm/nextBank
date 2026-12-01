package com.nextbank.transfer.application.port;

import com.nextbank.transfer.application.DependencyUnavailableException;
import com.nextbank.transfer.application.HoldOutcome;
import com.nextbank.transfer.domain.Transfer;
import java.util.UUID;

/** Outbound port to the ledger's fund holds. Every command is idempotent by transfer id: repeating is always safe. */
public interface HoldClient {

    /** @return Held, Settled/Released (the hold already moved on), or Rejected (e.g. insufficient funds) */
    HoldOutcome reserve(Transfer transfer) throws DependencyUnavailableException;

    /** @return Settled, Expired, Released (resolved the other way), Absent, or Rejected (e.g. account frozen) */
    HoldOutcome settle(UUID transferId) throws DependencyUnavailableException;

    /** @return Released or Absent (both mean: no money is held any more) */
    HoldOutcome release(UUID transferId) throws DependencyUnavailableException;
}
