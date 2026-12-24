package com.shopmcp.user.dto.request;

import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.validation.ValidationPatterns;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record InternalUserSearchRequest(
        @Size(max = 100) String search,
        @Pattern(regexp = ValidationPatterns.ROLE_NAME) String role,
        UserStatus status,
        Instant createdFrom,
        Instant createdTo,
        @Min(0) Integer page,
        @Min(1) @Max(100) Integer size,
        String sort) {

    public boolean hasDateRange() {
        return createdFrom != null || createdTo != null;
    }
}
