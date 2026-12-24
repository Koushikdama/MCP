package com.shopmcp.order.repository;

import com.shopmcp.order.entity.SupportQueryStatus;
import com.shopmcp.order.entity.SupportQueryType;

public record SupportSearchCriteria(String userId, SupportQueryType type, SupportQueryStatus status) {
}
