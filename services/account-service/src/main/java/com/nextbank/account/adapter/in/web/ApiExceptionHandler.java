package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.AccountNotFoundException;
import com.nextbank.account.application.HoldExpiredException;
import com.nextbank.account.application.HoldNotActiveException;
import com.nextbank.account.application.HoldNotFoundException;
import com.nextbank.account.application.CustomerBlockedException;
import com.nextbank.account.application.InvalidPageRequestException;
import com.nextbank.account.application.ReferenceConflictException;
import com.nextbank.account.application.UnsupportedCurrencyException;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.NotAccountOwnerException;
import com.nextbank.account.domain.CurrencyMismatchException;
import com.nextbank.account.domain.InsufficientFundsException;
import com.nextbank.account.domain.InvalidAccountStateException;
import com.nextbank.account.domain.InvalidJournalException;
import com.nextbank.account.domain.InvalidMoneyException;
import com.nextbank.account.domain.NonPositiveAmountException;
import com.nextbank.account.domain.SameAccountTransferException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps every failure to an RFC 9457 problem document ({@code application/problem+json}).
 * Status policy: 400 = the request is malformed; 404 = unknown resource; 409 = conflicts with current state;
 * 422 = well-formed but violates a business rule; 503 = retry later. Internal details are never leaked.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private static ProblemDetail problem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setType(URI.create("urn:nextbank:problem:" + slug));
        p.setTitle(title);
        p.setProperty("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY));
        return p;
    }

    @ExceptionHandler(AccountNotFoundException.class)
    ProblemDetail notFound(AccountNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "account-not-found", "Account not found", e.getMessage());
    }

    @ExceptionHandler(HoldNotFoundException.class)
    ProblemDetail holdNotFound(HoldNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "hold-not-found", "Fund hold not found", e.getMessage());
    }

    @ExceptionHandler(HoldNotActiveException.class)
    ProblemDetail holdNotActive(HoldNotActiveException e) {
        return problem(HttpStatus.CONFLICT, "hold-not-active", "Fund hold already resolved", e.getMessage());
    }

    @ExceptionHandler(HoldExpiredException.class)
    ProblemDetail holdExpired(HoldExpiredException e) {
        return problem(HttpStatus.CONFLICT, "hold-expired", "Fund hold expired", e.getMessage());
    }

    @ExceptionHandler(ForbiddenException.class)
    ProblemDetail forbidden(ForbiddenException e) {
        return problem(HttpStatus.FORBIDDEN, "forbidden", "Forbidden", e.getMessage());
    }

    @ExceptionHandler(NotAccountOwnerException.class)
    ProblemDetail notOwner(NotAccountOwnerException e) {
        // generic on purpose: the same answer whether the account is someone else's or does not exist
        return problem(HttpStatus.FORBIDDEN, "not-account-owner", "Not the account owner",
                "The initiator does not own the source account.");
    }

    @ExceptionHandler(CustomerBlockedException.class)
    ProblemDetail customerBlocked(CustomerBlockedException e) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "customer-blocked", "Customer blocked",
                "The customer is blocked and cannot send money or open accounts.");
    }

    @ExceptionHandler(InsufficientFundsException.class)
    ProblemDetail insufficientFunds(InsufficientFundsException e) {
        // deliberately generic: the message carries balances that the caller does not need to see
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "insufficient-funds", "Insufficient funds",
                "The account does not have enough available funds for this operation.");
    }

    @ExceptionHandler(InvalidAccountStateException.class)
    ProblemDetail invalidState(InvalidAccountStateException e) {
        return problem(HttpStatus.CONFLICT, "invalid-account-state", "Operation not allowed in the current state",
                e.getMessage());
    }

    @ExceptionHandler(ReferenceConflictException.class)
    ProblemDetail idempotencyConflict(ReferenceConflictException e) {
        return problem(HttpStatus.CONFLICT, "idempotency-conflict", "Idempotency key reused", e.getMessage());
    }

    @ExceptionHandler({NonPositiveAmountException.class, SameAccountTransferException.class,
            UnsupportedCurrencyException.class, InvalidMoneyException.class, CurrencyMismatchException.class,
            InvalidJournalException.class})
    ProblemDetail businessRule(RuntimeException e) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "business-rule-violation", "Business rule violated",
                e.getMessage());
    }

    @ExceptionHandler(InvalidPageRequestException.class)
    ProblemDetail badPage(InvalidPageRequestException e) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request", e.getMessage());
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> lockTimeout(PessimisticLockingFailureException e) {
        log.warn("Could not obtain a row lock in time", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1")
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "lock-timeout", "Temporarily unavailable",
                        "The account is busy. Retry the same request; it is safe because it is idempotent."));
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unhandled exception", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal error",
                "An unexpected error occurred. Quote the correlationId when reporting it.");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "invalid-request", "Invalid request",
                "The request body failed validation.");
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> Map.of("field", f.getField(), "message", String.valueOf(f.getDefaultMessage()))).toList();
        p.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(p);
    }

    /** Spring's own exceptions (bad JSON, bad UUID, missing header, 404 route...) get the same envelope. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        // The base class builds the ProblemDetail itself when body is null, so decorate the finished response.
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail p) {
            p.setProperty("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY));
            if (p.getType() == null || "about:blank".equals(p.getType().toString())) {
                p.setType(URI.create("urn:nextbank:problem:invalid-request"));
            }
        }
        return response;
    }
}
