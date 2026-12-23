package com.shopmcp.user.dto.response;

import com.shopmcp.user.entity.UserStatus;
import java.time.Instant;
import java.util.List;

public record ManagedUserSummaryResponse(String id, String email, String firstName, String lastName, String phone,
                                         UserStatus status, List<String> roles, List<String> permissions,
                                         Instant lastLoginAt, Instant createdAt) {
}
