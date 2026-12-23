package com.shopmcp.order.repository;

import com.shopmcp.order.entity.IdempotencyRecord;

public sealed interface ClaimResult {

    IdempotencyRecord record();

    record Acquired(IdempotencyRecord record) implements ClaimResult {
    }

    record Existing(IdempotencyRecord record) implements ClaimResult {
    }
}
