package com.nextbank.risk.config;

import com.nextbank.risk.application.RiskAssessmentService;
import com.nextbank.risk.application.port.AssessmentRepository;
import com.nextbank.risk.domain.Money;
import com.nextbank.risk.domain.RiskPolicy;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the framework-free rules and use case. Every limit is an explicit property. */
@Configuration(proxyBeanMethods = false)
class RiskConfig {

    @Bean
    RiskPolicy riskPolicy(@Value("${nextbank.risk.currency:EUR}") String currency,
            @Value("${nextbank.risk.max-amount:10000.00}") String maxAmount,
            @Value("${nextbank.risk.velocity.max-approved:5}") int velocityMaxApproved,
            @Value("${nextbank.risk.daily-limit:20000.00}") String dailyLimit) {
        return new RiskPolicy(Money.of(maxAmount, currency), velocityMaxApproved, Money.of(dailyLimit, currency));
    }

    @Bean
    RiskAssessmentService riskAssessmentService(AssessmentRepository assessments, RiskPolicy policy, Clock clock,
            @Value("${nextbank.risk.velocity.window:10m}") Duration window) {
        return new RiskAssessmentService(assessments, policy, clock, window);
    }
}
