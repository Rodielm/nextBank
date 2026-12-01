package com.nextbank.account.application;

import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import java.util.List;

/** Keyset page of accounts: {@code next} is the id to pass as {@code after}, or null on the last page. */
public record AccountPage(List<Account> items, AccountId next) {}
