package com.nextbank.risk.application;

import com.nextbank.risk.domain.Assessment;

public record AssessmentResult(Assessment assessment, boolean replayed) {}
