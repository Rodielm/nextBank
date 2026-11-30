package com.nextbank.account.application;

import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.Money;

/** A signed change to one account: positive = credit, negative = debit. */
record Movement(AccountId accountId, Money amount) {}
