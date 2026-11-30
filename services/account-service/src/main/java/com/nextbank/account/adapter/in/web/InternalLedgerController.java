package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.PostingResult;
import com.nextbank.account.application.TransferService;
import com.nextbank.account.domain.AccountId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service API used by the Transfer Service. It must never be routed through the public gateway.
 * Authentication of the caller arrives with the security phase; until then it is open (local use only).
 */
@RestController
@RequestMapping("/internal/v1/ledger")
@Tag(name = "Internal ledger")
class InternalLedgerController {

    private final TransferService transfers;
    private final ApiMapper mapper;

    InternalLedgerController(TransferService transfers, ApiMapper mapper) {
        this.transfers = transfers;
        this.mapper = mapper;
    }

    @PostMapping("/transfers")
    @Operation(summary = "Execute a transfer as one atomic ledger transaction. Idempotent by transferId")
    ResponseEntity<JournalResponse> transfer(@Valid @RequestBody TransferLedgerRequest request) {
        PostingResult result = transfers.transfer(request.transferId(), new AccountId(request.fromAccountId()),
                new AccountId(request.toAccountId()), mapper.toMoney(request.amount()));
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(mapper.toResponse(result.transaction()));
    }
}
