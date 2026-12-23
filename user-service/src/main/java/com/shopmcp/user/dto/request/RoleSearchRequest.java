package com.shopmcp.user.dto.request;

import com.shopmcp.user.entity.RoleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record RoleSearchRequest(
        RoleType type,
        @Size(max = 100) String search,
        @Min(0) Integer page,
        @Min(1) @Max(100) Integer size,
        String sort) {
}
