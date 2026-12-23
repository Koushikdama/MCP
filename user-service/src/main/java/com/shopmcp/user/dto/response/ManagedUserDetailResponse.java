package com.shopmcp.user.dto.response;

import com.shopmcp.user.entity.UserStatus;
import java.time.Instant;
import java.util.List;

public record ManagedUserDetailResponse(String id, String email, String firstName, String lastName, String phone,
                                        UserStatus status, List<String> roles, List<String> permissions,
                                        Instant lastLoginAt, int addressCount, Instant createdAt,
                                        Instant updatedAt) {
}
