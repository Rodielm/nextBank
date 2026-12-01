package com.nextbank.risk.adapter.in.web;

import com.nextbank.risk.application.AssessmentResult;
import com.nextbank.risk.application.RiskAssessmentService;
import com.nextbank.risk.domain.Assessment;
import com.nextbank.risk.domain.Money;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Service-to-service API for the Transfer Service. Never routed through a public gateway. */
@RestController
@RequestMapping("/internal/v1/assessments")
@Tag(name = "Risk assessments")
class AssessmentController {

    private final RiskAssessmentService service;

    AssessmentController(RiskAssessmentService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Assess a transfer. Idempotent by transferId: a retry returns the original decision")
    ResponseEntity<AssessmentResponse> assess(@Valid @RequestBody AssessmentRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        AssessmentResult result = service.assess(JwtCallers.from(jwt), request.transferId(), request.initiatedBy(),
                request.fromAccountId(), request.toAccountId(),
                Money.of(request.amount().amount(), request.amount().currency()));
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(toResponse(result.assessment()));
    }

    @GetMapping("/{transferId}")
    AssessmentResponse get(@PathVariable UUID transferId, @AuthenticationPrincipal Jwt jwt) {
        return toResponse(service.get(JwtCallers.from(jwt), transferId));
    }

    private static AssessmentResponse toResponse(Assessment a) {
        return new AssessmentResponse(a.transferId(), a.verdict().decision(), a.verdict().reason(), a.assessedAt());
    }
}
