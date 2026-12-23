package com.shopmcp.order.service;

import com.shopmcp.order.entity.IdempotencyScope;

public record IdempotentRequest(String userId, IdempotencyScope scope, String key, String path, Object body) {
}
