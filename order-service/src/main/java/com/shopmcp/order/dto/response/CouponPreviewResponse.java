package com.shopmcp.order.dto.response;

import java.math.BigDecimal;

public record CouponPreviewResponse(String code, String description, BigDecimal subtotal, BigDecimal discount,
                                    BigDecimal shippingFee, BigDecimal totalAmount, String currency) {
}
