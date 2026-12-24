package com.shopmcp.order.dto.request;

import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CheckoutRequest(
        @NotBlank @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String addressId,
        @Size(max = 500) String note,
        @Pattern(regexp = RequestPatterns.COUPON_CODE, message = RequestPatterns.COUPON_CODE_MESSAGE)
        String couponCode) {
}
