package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.AccountNotFoundException;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.UnsupportedCurrencyException;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.AccountStatus;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.InvalidAccountStateException;
import com.nextbank.account.domain.Money;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class AccountLifecycleIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");

    @Autowired AccountLifecycleService lifecycle;
    @Autowired FundingService funding;

    @Test
    void opensAndReloadsAnAccountFromTheDatabase() {
        CustomerId owner = new CustomerId(UUID.randomUUID());
        Account opened = lifecycle.open(owner, EUR);

        Account loaded = lifecycle.get(opened.id());
        assertThat(loaded.customerId()).isEqualTo(owner);
        assertThat(loaded.status()).isEqualTo(AccountStatus.OPEN);
        assertThat(loaded.balance()).isEqualTo(Money.eur("0.00"));
        assertThat(loaded.currency()).isEqualTo(EUR);
    }

    @Test
    void onlyEurIsSupportedInTheMvp() {
        assertThatThrownBy(() -> lifecycle.open(new CustomerId(UUID.randomUUID()), Currency.getInstance("USD")))
                .isInstanceOf(UnsupportedCurrencyException.class);
    }

    @Test
    void freezeUnfreezeAndClosePersist() {
        AccountId id = lifecycle.open(new CustomerId(UUID.randomUUID()), EUR).id();
        lifecycle.freeze(id);
        assertThat(lifecycle.get(id).status()).isEqualTo(AccountStatus.FROZEN);
        lifecycle.unfreeze(id);
        assertThat(lifecycle.get(id).status()).isEqualTo(AccountStatus.OPEN);
        lifecycle.close(id);
        assertThat(lifecycle.get(id).status()).isEqualTo(AccountStatus.CLOSED);
        assertThatThrownBy(() -> lifecycle.freeze(id)).isInstanceOf(InvalidAccountStateException.class);
    }

    @Test
    void cannotCloseAnAccountThatHoldsMoney() {
        AccountId id = lifecycle.open(new CustomerId(UUID.randomUUID()), EUR).id();
        funding.fund(UUID.randomUUID(), id, Money.eur("10.00"));
        assertThatThrownBy(() -> lifecycle.close(id)).isInstanceOf(InvalidAccountStateException.class);
        assertThat(lifecycle.get(id).status()).isEqualTo(AccountStatus.OPEN);
    }

    @Test
    void unknownAccountIsReportedAsNotFound() {
        assertThatThrownBy(() -> lifecycle.get(AccountId.newId())).isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> lifecycle.freeze(AccountId.newId())).isInstanceOf(AccountNotFoundException.class);
    }
}
