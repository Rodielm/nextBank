package com.nextbank.account.adapter.in.web;

import com.nextbank.account.domain.EntryDirection;
import java.util.UUID;

public record EntryResponse(UUID entryId, UUID accountId, EntryDirection direction, MoneyDto amount) {}
