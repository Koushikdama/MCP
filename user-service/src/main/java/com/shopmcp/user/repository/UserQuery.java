package com.shopmcp.user.repository;

import com.shopmcp.user.entity.UserStatus;
import java.time.Instant;

public record UserQuery(UserStatus status, String role, String searchToken, String sortField, boolean descending,
                        int offset, int limit, Instant createdFrom, Instant createdTo) {

    public UserQuery(UserStatus status, String role, String searchToken, String sortField, boolean descending,
                     int offset, int limit) {
        this(status, role, searchToken, sortField, descending, offset, limit, null, null);
    }
}
