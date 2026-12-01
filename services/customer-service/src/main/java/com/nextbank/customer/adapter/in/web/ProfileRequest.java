package com.nextbank.customer.adapter.in.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Transport-level checks only (shape and size); the business rules are enforced by the domain. */
record ProfileRequest(@NotBlank @Size(max = 120) String fullName, @NotBlank @Size(max = 254) String email) {}
