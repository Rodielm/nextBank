package com.nextbank.account.adapter.in.web;

import com.nextbank.account.domain.AccountStatus;
import java.time.Instant;
import java.util.UUID;

public record AccountResponse(UUID id, UUID customerId, String currency, AccountStatus status, MoneyDto balance,
        Instant openedAt, MoneyDto reserved, MoneyDto available) {}
