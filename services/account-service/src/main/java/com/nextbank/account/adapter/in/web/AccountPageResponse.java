package com.nextbank.account.adapter.in.web;

import java.util.List;
import java.util.UUID;

/** {@code next} is the id to pass back as {@code ?after=}; absent on the last page. */
public record AccountPageResponse(List<AccountResponse> items, UUID next) {}
