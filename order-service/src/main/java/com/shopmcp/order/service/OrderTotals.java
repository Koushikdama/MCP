package com.shopmcp.order.service;

import java.math.BigDecimal;

public record OrderTotals(BigDecimal subtotal, BigDecimal shippingFee, BigDecimal totalAmount, int itemCount) {
}
