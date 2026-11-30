package com.nextbank.account.adapter.in.web;

import java.util.List;

/** {@code nextCursor} is opaque: pass it back unchanged as {@code ?cursor=}. Absent on the last page. */
public record EntryPageResponse(List<TransactionEntryResponse> items, String nextCursor) {}
