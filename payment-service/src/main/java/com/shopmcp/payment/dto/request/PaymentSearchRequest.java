package com.shopmcp.payment.dto.request;

import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.validation.ValidationPatterns;
import com.shopmcp.payment.web.PageQuery;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;

public record PaymentSearchRequest(
        PaymentStatus status,
        @Pattern(regexp = ValidationPatterns.UUID) String orderId,
        @Pattern(regexp = ValidationPatterns.UUID) String userId,
        Instant from,
        Instant to,
        @Min(0) Integer page,
        @Min(1) @Max(PageQuery.MAX_SIZE) Integer size,
        @Pattern(regexp = ValidationPatterns.PAYMENT_SORT) String sort) {

    public static final String DEFAULT_SORT = "createdAt,desc";
    private static final int FIRST_PAGE = 0;

    public PaymentSearchRequest {
        page = page == null ? FIRST_PAGE : page;
        size = size == null ? PageQuery.DEFAULT_SIZE : size;
        sort = sort == null || sort.isBlank() ? DEFAULT_SORT : sort;
    }

    @AssertTrue(message = "from must be before to")
    public boolean isRangeValid() {
        return from == null || to == null || from.isBefore(to);
    }
}
