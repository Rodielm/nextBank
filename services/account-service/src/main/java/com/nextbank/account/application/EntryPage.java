package com.nextbank.account.application;

import java.util.List;

/** One page of entries, newest first. {@code next} is null on the last page. */
public record EntryPage(List<EntryView> items, EntryCursor next) {}
