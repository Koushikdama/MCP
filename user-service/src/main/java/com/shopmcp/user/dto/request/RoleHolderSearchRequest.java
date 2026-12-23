package com.shopmcp.user.dto.request;

import com.shopmcp.user.entity.UserStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record RoleHolderSearchRequest(
        @Min(0) Integer page,
        @Min(1) @Max(100) Integer size,
        String sort,
        UserStatus status) {
}
