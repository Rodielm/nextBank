package com.nextbank.customer.application;

import java.util.List;
import java.util.UUID;

/** Keyset page: {@code next} is the id to pass as {@code after}, or null on the last page. */
public record CustomerPage(List<CustomerView> items, UUID next) {}
