package com.nextbank.risk.domain;

/** Why a transfer was rejected. New codes may be added; consumers treat an unknown code as a generic rejection. */
public enum ReasonCode { AMOUNT_LIMIT_EXCEEDED, VELOCITY_LIMIT_EXCEEDED, DAILY_LIMIT_EXCEEDED }
