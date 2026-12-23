package com.shopmcp.user.support;

import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.security.SystemRole;
import java.time.Instant;
import java.util.List;

public final class Users {

    public static final Instant CREATED = Instant.parse("2026-10-05T11:20:45Z");

    private Users() {
    }

    public static User customer(String id) {
        return user(id, UserStatus.ACTIVE, List.of(SystemRole.USER.name()));
    }

    public static User admin(String id) {
        return user(id, UserStatus.ACTIVE, List.of(SystemRole.USER.name(), SystemRole.ADMIN.name()));
    }

    public static User user(String id, UserStatus status, List<String> roles) {
        return new User(id, id + "@example.com", "Asha", "Rao", "+919876543210", status, roles, null, false, 0,
                CREATED, CREATED);
    }
}
