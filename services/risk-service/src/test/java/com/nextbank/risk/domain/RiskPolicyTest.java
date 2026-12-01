package com.nextbank.risk.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RiskPolicyTest {

    // max 1000.00 per transfer, at most 3 approved per window, 2500.00 per rolling day
    final RiskPolicy policy = new RiskPolicy(Money.eur("1000.00"), 3, Money.eur("2500.00"));
    final Money none = Money.eur("0.00");

    @Test
    void anOrdinaryTransferIsApproved() {
        assertThat(policy.evaluate(Money.eur("100.00"), 0, none)).isEqualTo(Verdict.approved());
    }

    @Test
    void theAmountLimitIsInclusive() {
        assertThat(policy.evaluate(Money.eur("1000.00"), 0, none).decision()).isEqualTo(Decision.APPROVED);
        assertThat(policy.evaluate(Money.eur("1000.01"), 0, none)).isEqualTo(Verdict.rejected(ReasonCode.AMOUNT_LIMIT_EXCEEDED));
    }

    @Test
    void velocityRejectsOnceTheMaximumIsReached() {
        assertThat(policy.evaluate(Money.eur("1.00"), 2, none).decision()).isEqualTo(Decision.APPROVED);
        assertThat(policy.evaluate(Money.eur("1.00"), 3, none)).isEqualTo(Verdict.rejected(ReasonCode.VELOCITY_LIMIT_EXCEEDED));
    }

    @Test
    void theDailyLimitCountsWhatWasAlreadyApprovedPlusThisTransfer() {
        assertThat(policy.evaluate(Money.eur("500.00"), 0, Money.eur("2000.00")).decision()).isEqualTo(Decision.APPROVED);
        assertThat(policy.evaluate(Money.eur("500.01"), 0, Money.eur("2000.00")))
                .isEqualTo(Verdict.rejected(ReasonCode.DAILY_LIMIT_EXCEEDED));
    }

    @Test
    void whenSeveralRulesFailTheFirstInOrderWins() {
        assertThat(policy.evaluate(Money.eur("5000.00"), 9, Money.eur("9000.00")).reason())
                .isEqualTo(ReasonCode.AMOUNT_LIMIT_EXCEEDED);
        assertThat(policy.evaluate(Money.eur("500.00"), 9, Money.eur("9000.00")).reason())
                .isEqualTo(ReasonCode.VELOCITY_LIMIT_EXCEEDED);
    }

    @Test
    void refusesNonsenseInputsAndConfiguration() {
        assertThatThrownBy(() -> policy.evaluate(Money.eur("0.00"), 0, none)).isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> policy.evaluate(Money.eur("-1.00"), 0, none)).isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> new RiskPolicy(Money.eur("0.00"), 3, Money.eur("1.00"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RiskPolicy(Money.eur("1.00"), 0, Money.eur("1.00"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aVerdictAlwaysHasExactlyTheReasonItNeeds() {
        assertThatThrownBy(() -> new Verdict(Decision.REJECTED, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Verdict(Decision.APPROVED, ReasonCode.AMOUNT_LIMIT_EXCEEDED)).isInstanceOf(IllegalArgumentException.class);
    }
}
