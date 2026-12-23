package com.shopmcp.user.repository;

import com.shopmcp.user.entity.UserStatus;

public record UserQuery(UserStatus status, String role, String searchToken, String sortField, boolean descending,
                        int offset, int limit) {
}
