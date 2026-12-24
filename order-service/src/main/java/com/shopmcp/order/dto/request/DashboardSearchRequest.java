package com.shopmcp.order.dto.request;

import com.shopmcp.order.validation.RequestPatterns;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record DashboardSearchRequest(
        @NotNull DashboardSearchType type,
        @Size(max = 100) String q,
        String status,
        @Size(max = 40) String role,
        @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String userId,
        @Pattern(regexp = RequestPatterns.UUID, message = RequestPatterns.UUID_MESSAGE) String vendorId,
        Instant from,
        Instant to,
        Integer page,
        Integer size,
        String sort) {
}
