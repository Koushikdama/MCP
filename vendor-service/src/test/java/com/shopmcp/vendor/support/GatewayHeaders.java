package com.shopmcp.vendor.support;

import com.shopmcp.vendor.security.InternalHeaders;
import com.shopmcp.vendor.security.Permission;
import com.shopmcp.vendor.security.SystemRole;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;

public final class GatewayHeaders {

    public static final String CUSTOM_ROLE = "VENDOR_MANAGER";

    private GatewayHeaders() {
    }

    public static Consumer<HttpHeaders> user(String userId, Permission... permissions) {
        return caller(userId, List.of(SystemRole.USER.name()), permissions);
    }

    public static Consumer<HttpHeaders> vendor(String userId, Permission... permissions) {
        return caller(userId, List.of(SystemRole.USER.name(), SystemRole.VENDOR.name()), permissions);
    }

    public static Consumer<HttpHeaders> admin(String userId, Permission... permissions) {
        return caller(userId, List.of(SystemRole.USER.name(), SystemRole.ADMIN.name()), permissions);
    }

    public static Consumer<HttpHeaders> staff(String userId, Permission... permissions) {
        return caller(userId, List.of(SystemRole.USER.name(), CUSTOM_ROLE), permissions);
    }

    public static Consumer<HttpHeaders> permissions(Permission... permissions) {
        return headers -> headers.set(InternalHeaders.USER_PERMISSIONS, join(permissions));
    }

    private static Consumer<HttpHeaders> caller(String userId, List<String> roles, Permission... permissions) {
        return headers -> {
            headers.set(InternalHeaders.USER_ID, userId);
            headers.set(InternalHeaders.USER_ROLES, String.join(",", roles));
            headers.set(InternalHeaders.USER_PERMISSIONS, join(permissions));
        };
    }

    private static String join(Permission... permissions) {
        return Arrays.stream(permissions).map(Permission::value).collect(Collectors.joining(","));
    }
}
