package com.nextbank.customer.adapter.in.web;

import java.time.Instant;
import java.util.UUID;

record CustomerResponse(UUID id, String fullName, String email, String status, Instant createdAt, Instant updatedAt) {}
