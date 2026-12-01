package com.nextbank.risk.adapter.in.web;

import com.nextbank.risk.domain.Decision;
import com.nextbank.risk.domain.ReasonCode;
import java.time.Instant;
import java.util.UUID;

public record AssessmentResponse(UUID transferId, Decision decision, ReasonCode reasonCode, Instant assessedAt) {}
