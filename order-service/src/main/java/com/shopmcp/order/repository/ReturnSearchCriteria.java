package com.shopmcp.order.repository;

import com.shopmcp.order.entity.ReturnStatus;

public record ReturnSearchCriteria(String userId, String vendorId, ReturnStatus status) {
}
