package com.nextbank.risk.domain;

import java.util.Objects;

/**
 * The rules, as pure functions of the numbers they are given. Evaluated in this order, the first that fails wins:
 * <ol>
 *   <li>a single transfer above {@code maxAmount};</li>
 *   <li>too many already APPROVED transfers by the same initiator inside the velocity window;</li>
 *   <li>approved volume of the last 24 hours plus this transfer above {@code dailyLimit}.</li>
 * </ol>
 * Only approved transfers count towards the velocity and daily rules: a rejected attempt moves no money, so it
 * must not lock a customer out by itself.
 */
public final class RiskPolicy {

    private final Money maxAmount;
    private final int velocityMaxApproved;
    private final Money dailyLimit;

    public RiskPolicy(Money maxAmount, int velocityMaxApproved, Money dailyLimit) {
        this.maxAmount = Objects.requireNonNull(maxAmount, "maxAmount");
        this.dailyLimit = Objects.requireNonNull(dailyLimit, "dailyLimit");
        if (!maxAmount.isPositive() || !dailyLimit.isPositive() || velocityMaxApproved < 1) {
            throw new IllegalArgumentException("Limits must be positive");
        }
        this.velocityMaxApproved = velocityMaxApproved;
    }

    public Money currencyReference() {
        return maxAmount;
    }

    public Verdict evaluate(Money amount, int approvedInWindow, Money approvedInLastDay) {
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        if (amount.compareTo(maxAmount) > 0) {
            return Verdict.rejected(ReasonCode.AMOUNT_LIMIT_EXCEEDED);
        }
        if (approvedInWindow >= velocityMaxApproved) {
            return Verdict.rejected(ReasonCode.VELOCITY_LIMIT_EXCEEDED);
        }
        if (approvedInLastDay.plus(amount).compareTo(dailyLimit) > 0) {
            return Verdict.rejected(ReasonCode.DAILY_LIMIT_EXCEEDED);
        }
        return Verdict.approved();
    }
}
