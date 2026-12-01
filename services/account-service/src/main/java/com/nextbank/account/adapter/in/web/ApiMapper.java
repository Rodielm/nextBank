package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.EntryView;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.EntryDirection;
import com.nextbank.account.domain.JournalTransaction;
import com.nextbank.account.domain.LedgerEntry;
import com.nextbank.account.domain.Money;
import java.util.UUID;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * Domain to wire mapping. MapStruct generates the record-to-record mappings; Account and Money use plain
 * methods because the domain deliberately avoids JavaBean getters. Unmapped target fields fail the build.
 */
@Mapper(componentModel = "spring")
interface ApiMapper {

    default AccountResponse toResponse(Account a) {
        return new AccountResponse(a.id().value(), a.customerId() == null ? null : a.customerId().value(),
                a.currency().getCurrencyCode(), a.status(), toDto(a.balance()), a.openedAt(),
                toDto(a.reserved()), toDto(a.available()));
    }

    @Mapping(target = "transactionId", source = "id")
    JournalResponse toResponse(JournalTransaction tx);

    @Mapping(target = "entryId", source = "id")
    @Mapping(target = "direction", expression = "java(entry.direction())")
    EntryResponse toResponse(LedgerEntry entry);

    @Mapping(target = "direction", expression = "java(view.amount().isPositive() ? EntryDirection.CREDIT : EntryDirection.DEBIT)")
    TransactionEntryResponse toResponse(EntryView view);

    default HoldResponse toResponse(com.nextbank.account.application.HoldResult r) {
        var h = r.hold();
        return new HoldResponse(h.transferId(), h.accountId().value(), h.toAccountId().value(), toDto(h.amount()),
                h.status(), h.createdAt(), h.expiresAt(), h.resolvedAt(), r.ledgerTransactionId());
    }

    default MoneyDto toDto(Money m) {
        return new MoneyDto(m.amount().toPlainString(), m.currency().getCurrencyCode());
    }

    default Money toMoney(MoneyDto dto) {
        return Money.of(dto.amount(), dto.currency());
    }

    default UUID toUuid(AccountId id) {
        return id.value();
    }
}
