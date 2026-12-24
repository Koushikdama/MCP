package com.shopmcp.order.dto.request;

import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record CouponPreviewRequest(
        @NotBlank @Pattern(regexp = RequestPatterns.COUPON_CODE, message = RequestPatterns.COUPON_CODE_MESSAGE)
        String code) {
}
