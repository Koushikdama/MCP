package com.shopmcp.user.repository;

import com.shopmcp.user.entity.RoleType;

public record RoleQuery(RoleType type, String searchToken, String sortField, boolean descending, int offset,
                        int limit) {
}
