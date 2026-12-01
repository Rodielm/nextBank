package com.nextbank.risk.application;

import com.nextbank.risk.application.port.AssessmentRepository;
import com.nextbank.risk.application.security.Audit;
import com.nextbank.risk.application.security.Caller;
import com.nextbank.risk.application.security.ForbiddenException;
import com.nextbank.risk.application.security.Role;
import com.nextbank.risk.domain.Assessment;
import com.nextbank.risk.domain.Money;
import com.nextbank.risk.domain.NonPositiveAmountException;
import com.nextbank.risk.domain.RiskPolicy;
import com.nextbank.risk.domain.Verdict;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decides whether a transfer may proceed (ADR-0013). Idempotent by {@code transferId}: the first decision is
 * stored and every retry returns that same decision, even if the rules or the customer's history changed in
 * between, because the saga must see a stable answer.
 */
@Service
@Transactional
public class RiskAssessmentService {

    static final Duration DAY = Duration.ofHours(24);

    private final AssessmentRepository assessments;
    private final RiskPolicy policy;
    private final Clock clock;
    private final Duration velocityWindow;

    public RiskAssessmentService(AssessmentRepository assessments, RiskPolicy policy, Clock clock,
            Duration velocityWindow) {
        this.assessments = assessments;
        this.policy = policy;
        this.clock = clock;
        this.velocityWindow = velocityWindow;
    }

    public AssessmentResult assess(Caller caller, UUID transferId, UUID initiatedBy, UUID from, UUID to, Money amount) {
        requireRiskClient(caller, "risk.assess", transferId);
        Objects.requireNonNull(initiatedBy, "initiatedBy");
        if (!amount.currency().equals(policy.currencyReference().currency())) {
            throw new UnsupportedCurrencyException(amount.currency().getCurrencyCode());
        }
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        assessments.lockInitiator(initiatedBy);

        var existing = assessments.find(transferId);
        if (existing.isPresent()) {
            if (!existing.get().sameRequest(initiatedBy, from, to, amount)) {
                throw new ReferenceConflictException(transferId);
            }
            return new AssessmentResult(existing.get(), true);
        }
        Instant now = clock.instant();
        int recent = assessments.countApprovedSince(initiatedBy, now.minus(velocityWindow));
        Money lastDay = assessments.sumApprovedSince(initiatedBy, now.minus(DAY), amount.currency());
        Verdict verdict = policy.evaluate(amount, recent, lastDay);
        Assessment assessment = new Assessment(transferId, initiatedBy, from, to, amount, verdict, now);
        assessments.insert(assessment);
        Audit.allowed(caller, "risk.assess", transferId + " decision=" + verdict.decision()
                + (verdict.reason() == null ? "" : " reason=" + verdict.reason()));
        return new AssessmentResult(assessment, false);
    }

    @Transactional(readOnly = true)
    public Assessment get(Caller caller, UUID transferId) {
        requireRiskClient(caller, "risk.read", transferId);
        return assessments.find(transferId).orElseThrow(() -> new AssessmentNotFoundException(transferId));
    }

    private static void requireRiskClient(Caller caller, String action, UUID transferId) {
        try {
            caller.require(Role.RISK_CLIENT);
        } catch (ForbiddenException e) {
            Audit.denied(caller, action, transferId.toString());
            throw e;
        }
    }
}
