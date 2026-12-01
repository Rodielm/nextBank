package com.nextbank.customer.adapter.in.web;

import com.nextbank.customer.application.CustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Operator endpoints. URL rule (ADMIN) and use-case rule (ADMIN) must both hold. */
@RestController
@RequestMapping("/api/v1/admin/customers")
@Tag(name = "Customers (operator)")
class AdminCustomerController {

    private final CustomerService service;
    private final ApiMapper mapper;

    AdminCustomerController(CustomerService service, ApiMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    @Operation(summary = "List customers (keyset pagination by id)")
    CustomerPageResponse list(@RequestParam(required = false) UUID after,
            @RequestParam(defaultValue = "50") int limit, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(service.list(JwtCallers.from(jwt), after, limit));
    }

    @GetMapping("/{id}")
    CustomerResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(service.get(JwtCallers.from(jwt), id));
    }

    @PostMapping("/{id}/block")
    @Operation(summary = "Block a customer (idempotent)")
    CustomerResponse block(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(service.block(JwtCallers.from(jwt), id));
    }

    @PostMapping("/{id}/unblock")
    @Operation(summary = "Unblock a customer (idempotent)")
    CustomerResponse unblock(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(service.unblock(JwtCallers.from(jwt), id));
    }
}
