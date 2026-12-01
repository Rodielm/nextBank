package com.nextbank.transfer.application.port;

import com.nextbank.transfer.application.DependencyUnavailableException;
import com.nextbank.transfer.application.RiskOutcome;
import com.nextbank.transfer.domain.Transfer;

/** Outbound port to the Risk context. Idempotent by transfer id: a retry returns the ORIGINAL decision. */
public interface RiskClient {

    RiskOutcome assess(Transfer transfer) throws DependencyUnavailableException;
}
