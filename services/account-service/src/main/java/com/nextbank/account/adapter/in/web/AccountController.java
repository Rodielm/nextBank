package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.AccountQueryService;
import com.nextbank.account.application.EntryPage;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.PostingResult;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Currency;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Thin adapter: translates HTTP to use-case calls. No business rule lives here. */
@RestController
@RequestMapping("/api/v1/accounts")
@Tag(name = "Accounts")
class AccountController {

    private final AccountLifecycleService lifecycle;
    private final AccountQueryService queries;
    private final FundingService funding;
    private final ApiMapper mapper;

    AccountController(AccountLifecycleService lifecycle, AccountQueryService queries, FundingService funding,
            ApiMapper mapper) {
        this.lifecycle = lifecycle;
        this.queries = queries;
        this.funding = funding;
        this.mapper = mapper;
    }

    @PostMapping
    @Operation(summary = "Open an account for a customer (EUR only in the MVP)")
    ResponseEntity<AccountResponse> open(@Valid @RequestBody CreateAccountRequest request, @AuthenticationPrincipal Jwt jwt) {
        Account account = lifecycle.open(JwtCallers.from(jwt), new CustomerId(request.customerId()),
                Currency.getInstance(request.currency()));
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.id())).body(mapper.toResponse(account));
    }

    @GetMapping
    @Operation(summary = "List my accounts (an operator passes customerId). Keyset pagination by id")
    AccountPageResponse list(@Parameter(description = "Operators only: whose accounts") @RequestParam(required = false) UUID customerId,
            @Parameter(description = "Id of the last account of the previous page") @RequestParam(required = false) UUID after,
            @Parameter(description = "1-100, default 20") @RequestParam(required = false) Integer limit,
            @AuthenticationPrincipal Jwt jwt) {
        var page = queries.list(JwtCallers.from(jwt), customerId, after == null ? null : new AccountId(after), limit);
        return new AccountPageResponse(page.items().stream().map(mapper::toResponse).toList(),
                page.next() == null ? null : page.next().value());
    }

    @GetMapping("/{accountId}")
    @Operation(summary = "Get an account with its current balance")
    AccountResponse get(@PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(lifecycle.get(JwtCallers.from(jwt), new AccountId(accountId)));
    }

    @GetMapping("/{accountId}/transactions")
    @Operation(summary = "List ledger entries of an account, newest first, with keyset pagination")
    EntryPageResponse transactions(@PathVariable UUID accountId,
            @Parameter(description = "1-100, default 20") @RequestParam(required = false) Integer limit,
            @Parameter(description = "Opaque cursor from the previous page") @RequestParam(required = false) String cursor,
            @AuthenticationPrincipal Jwt jwt) {
        EntryPage page = queries.entries(JwtCallers.from(jwt), new AccountId(accountId), CursorCodec.decode(cursor), limit);
        return new EntryPageResponse(page.items().stream().map(mapper::toResponse).toList(),
                page.next() == null ? null : CursorCodec.encode(page.next()));
    }

    @PostMapping("/{accountId}/fundings")
    @Operation(summary = "Add simulated money. Idempotent by Idempotency-Key: 201 first time, 200 on replay")
    ResponseEntity<JournalResponse> fund(@PathVariable UUID accountId,
            @RequestHeader("Idempotency-Key") UUID idempotencyKey, @Valid @RequestBody FundingRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        PostingResult result = funding.fund(JwtCallers.from(jwt), idempotencyKey, new AccountId(accountId),
                mapper.toMoney(request.amount()));
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(mapper.toResponse(result.transaction()));
    }
}
