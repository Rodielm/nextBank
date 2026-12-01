package com.nextbank.customer.adapter.in.web;

import com.nextbank.customer.application.CustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The customer's own profile. There is no id in the URL: the profile is the caller's token subject. */
@RestController
@RequestMapping("/api/v1/customers/me")
@Tag(name = "Customers")
class CustomerController {

    private final CustomerService service;
    private final ApiMapper mapper;

    CustomerController(CustomerService service, ApiMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    @Operation(summary = "Get my profile (404 until I have registered)")
    CustomerResponse get(@AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(service.me(JwtCallers.from(jwt)));
    }

    @PutMapping
    @Operation(summary = "Register my profile, or update it. Idempotent: repeating the same body changes nothing.")
    CustomerResponse put(@Valid @RequestBody ProfileRequest request, @AuthenticationPrincipal Jwt jwt) {
        return mapper.toResponse(service.registerOrUpdateMe(JwtCallers.from(jwt), request.fullName(), request.email()));
    }
}
