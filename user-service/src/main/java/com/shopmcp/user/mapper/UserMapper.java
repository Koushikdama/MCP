package com.shopmcp.user.mapper;

import com.shopmcp.user.dto.response.AuthUserResponse;
import com.shopmcp.user.dto.response.ManagedUserDetailResponse;
import com.shopmcp.user.dto.response.ManagedUserSummaryResponse;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.dto.response.UserSummaryResponse;
import com.shopmcp.user.entity.User;
import java.util.List;

public final class UserMapper {

    private UserMapper() {
    }

    public static UserResponse toUserResponse(User user, List<String> permissions) {
        return new UserResponse(user.id(), user.email(), user.firstName(), user.lastName(), user.phone(),
                user.status(), user.roles(), permissions, user.lastLoginAt(), user.createdAt(), user.updatedAt());
    }

    public static AuthUserResponse toAuthUser(User user, List<String> permissions) {
        return new AuthUserResponse(user.id(), user.email(), user.firstName(), user.lastName(), user.roles(),
                permissions);
    }

    public static ManagedUserSummaryResponse toManagedSummary(User user, List<String> permissions) {
        return new ManagedUserSummaryResponse(user.id(), user.email(), user.firstName(), user.lastName(), user.phone(),
                user.status(), user.roles(), permissions, user.lastLoginAt(), user.createdAt());
    }

    public static ManagedUserDetailResponse toManagedDetail(User user, List<String> permissions) {
        return new ManagedUserDetailResponse(user.id(), user.email(), user.firstName(), user.lastName(), user.phone(),
                user.status(), user.roles(), permissions, user.lastLoginAt(), user.addressCount(), user.createdAt(),
                user.updatedAt());
    }

    public static UserSummaryResponse toSummary(User user) {
        return new UserSummaryResponse(user.id(), user.email(), user.firstName(), user.lastName(), user.phone(),
                user.status(), user.roles());
    }
}
