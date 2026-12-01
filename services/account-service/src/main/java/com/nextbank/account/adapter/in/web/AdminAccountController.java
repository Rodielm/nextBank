package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.domain.AccountId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Operator-only account administration. The URL rule requires ADMIN and the use case checks it again. */
@RestController
@RequestMapping("/api/v1/admin/accounts")
@Tag(name = "Administration")
class AdminAccountController {

    private final AccountLifecycleService lifecycle;
    private final ApiMapper mapper;

    AdminAccountController(AccountLifecycleService lifecycle, ApiMapper mapper) {
        this.lifecycle = lifecycle;
        this.mapper = mapper;
    }

    @PostMapping("/{accountId}/freeze")
    @Operation(summary = "Freeze an account: no money can enter or leave it")
    AccountResponse freeze(@PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(lifecycle.freeze(JwtCallers.from(jwt), new AccountId(accountId)));
    }

    @PostMapping("/{accountId}/unfreeze")
    @Operation(summary = "Lift a freeze")
    AccountResponse unfreeze(@PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(lifecycle.unfreeze(JwtCallers.from(jwt), new AccountId(accountId)));
    }

    @PostMapping("/{accountId}/close")
    @Operation(summary = "Close an account (its balance must be zero)")
    AccountResponse close(@PathVariable UUID accountId, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(lifecycle.close(JwtCallers.from(jwt), new AccountId(accountId)));
    }
}
