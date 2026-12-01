package com.nextbank.account.application.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.AccountNotFoundException;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import java.time.Instant;
import java.util.Currency;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The visibility rule as a table: who may see which account. */
class AccountAccessTest {

    static final Currency EUR = Currency.getInstance("EUR");
    final UUID owner = UUID.randomUUID();
    final UUID other = UUID.randomUUID();
    final Account account = Account.open(AccountId.newId(), new CustomerId(owner), EUR, Instant.now());
    final Account funding = Account.funding(AccountId.newId(), EUR, Instant.now());

    @Test
    void theOwnerSeesTheirAccount() {
        assertThat(AccountAccess.canSee(Caller.customer(owner), account)).isTrue();
    }

    @Test
    void anotherCustomerDoesNot() {
        assertThat(AccountAccess.canSee(Caller.customer(other), account)).isFalse();
    }

    @Test
    void anAdminSeesEveryAccountIncludingTheFundingAccount() {
        assertThat(AccountAccess.canSee(Caller.admin(other), account)).isTrue();
        assertThat(AccountAccess.canSee(Caller.admin(other), funding)).isTrue();
    }

    @Test
    void nobodyButAnAdminSeesTheOwnerlessFundingAccount() {
        assertThat(AccountAccess.canSee(Caller.customer(owner), funding)).isFalse();
    }

    @Test
    void aServiceIdentityIsNotACustomerEvenIfItsSubjectMatches() {
        assertThat(AccountAccess.canSee(Caller.ledgerClient(owner), account)).isFalse();
    }

    @Test
    void aCallerWithNoRoleSeesNothingEvenAsTheOwner() {
        assertThat(AccountAccess.canSee(new Caller(owner, Set.of()), account)).isFalse();
    }

    @Test
    void anInvisibleAccountIsReportedExactlyLikeAMissingOne() {
        assertThatThrownBy(() -> AccountAccess.requireVisible(Caller.customer(other), account))
                .isInstanceOf(AccountNotFoundException.class);
        assertThat(AccountAccess.requireVisible(Caller.customer(owner), account)).isSameAs(account);
    }

    @Test
    void requireRoleThrowsForAMissingRoleAndPassesForAGrantedOne() {
        assertThatThrownBy(() -> Caller.customer(owner).require(Role.ADMIN)).isInstanceOf(ForbiddenException.class);
        Caller.admin(owner).require(Role.ADMIN);
    }
}
