package com.nextbank.risk.adapter.in.web;

import com.nextbank.risk.application.AssessmentNotFoundException;
import com.nextbank.risk.application.ReferenceConflictException;
import com.nextbank.risk.application.UnsupportedCurrencyException;
import com.nextbank.risk.application.security.ForbiddenException;
import com.nextbank.risk.domain.InvalidMoneyException;
import com.nextbank.risk.domain.NonPositiveAmountException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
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

    @ExceptionHandler(AssessmentNotFoundException.class)
    ProblemDetail notFound(AssessmentNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "assessment-not-found", "Assessment not found", e.getMessage());
    }

    @ExceptionHandler(ForbiddenException.class)
    ProblemDetail forbidden(ForbiddenException e) {
        return problem(HttpStatus.FORBIDDEN, "forbidden", "Forbidden", e.getMessage());
    }

    @ExceptionHandler(ReferenceConflictException.class)
    ProblemDetail idempotencyConflict(ReferenceConflictException e) {
        return problem(HttpStatus.CONFLICT, "idempotency-conflict", "Idempotency key reused", e.getMessage());
    }

    @ExceptionHandler({NonPositiveAmountException.class, UnsupportedCurrencyException.class, InvalidMoneyException.class})
    ProblemDetail businessRule(RuntimeException e) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "business-rule-violation", "Business rule violated",
                e.getMessage());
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
