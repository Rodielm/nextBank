package com.nextbank.account.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record FundingRequest(@NotNull @Valid MoneyDto amount) {}
