package com.nextbank.transfer.adapter.in.web;

import com.nextbank.transfer.application.InitiationResult;
import com.nextbank.transfer.application.TransferCommand;
import com.nextbank.transfer.application.TransferInitiationService;
import com.nextbank.transfer.application.TransferQueryService;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.slf4j.MDC;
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

/** Thin adapter. The transfer is accepted asynchronously: 202 now, the outcome via the status resource. */
@RestController
@RequestMapping("/api/v1/transfers")
@Tag(name = "Transfers")
class TransferController {

    private final TransferInitiationService initiation;
    private final TransferQueryService queries;

    TransferController(TransferInitiationService initiation, TransferQueryService queries) {
        this.initiation = initiation;
        this.queries = queries;
    }

    @PostMapping
    @Operation(summary = "Request a transfer. 202 Accepted with a status resource; 200 when this Idempotency-Key "
            + "was already accepted; 409 when the key was used for a different request")
    ResponseEntity<TransferResponse> create(@RequestHeader("Idempotency-Key") UUID idempotencyKey,
            @Valid @RequestBody CreateTransferRequest request, @AuthenticationPrincipal Jwt jwt) {
        InitiationResult result = initiation.initiate(JwtCallers.from(jwt), idempotencyKey, new TransferCommand(request.fromAccountId(),
                request.toAccountId(), Money.of(request.amount().amount(), request.amount().currency()),
                MDC.get(CorrelationIdFilter.MDC_KEY)));
        return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .location(URI.create("/api/v1/transfers/" + result.transfer().id()))
                .body(toResponse(result.transfer()));
    }

    @GetMapping
    @Operation(summary = "List my transfers, newest first (an operator may pass initiatedBy, or omit it for everyone)")
    TransferPageResponse list(@RequestParam(required = false) UUID initiatedBy,
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor,
            @AuthenticationPrincipal Jwt jwt) {
        var page = queries.list(JwtCallers.from(jwt), initiatedBy, CursorCodec.decode(cursor), limit);
        return new TransferPageResponse(page.items().stream().map(TransferController::toResponse).toList(),
                page.next() == null ? null : CursorCodec.encode(page.next()));
    }

    @GetMapping("/{transferId}")
    @Operation(summary = "Get the current state of a transfer")
    TransferResponse get(@PathVariable UUID transferId, @AuthenticationPrincipal Jwt jwt) {
        return toResponse(queries.get(JwtCallers.from(jwt), transferId));
    }

    private static TransferResponse toResponse(Transfer t) {
        return new TransferResponse(t.id(), t.fromAccountId(), t.toAccountId(),
                new MoneyDto(t.amount().amount().toPlainString(), t.amount().currency().getCurrencyCode()),
                t.status(), t.failureCode(), t.ledgerTransactionId(), t.createdAt(), t.updatedAt(),
                t.status() == com.nextbank.transfer.domain.TransferStatus.PENDING ? t.sagaStep() : null);
    }
}
