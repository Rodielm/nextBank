package com.nextbank.transfer.adapter.in.web;

import java.util.List;

/** {@code nextCursor} is opaque: pass it back unchanged as {@code ?cursor=}. Absent on the last page. */
public record TransferPageResponse(List<TransferResponse> items, String nextCursor) {}
