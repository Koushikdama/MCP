package com.shopmcp.gateway.security;

import java.util.List;

public final class InternalHeaders {

    public static final String USER_ID = "X-User-Id";
    public static final String USER_EMAIL = "X-User-Email";
    public static final String USER_NAME = "X-User-Name";
    public static final String USER_ROLES = "X-User-Roles";
    public static final String USER_PERMISSIONS = "X-User-Permissions";
    public static final List<String> FORWARDED_USER = List.of(USER_ID, USER_EMAIL, USER_NAME, USER_ROLES,
            USER_PERMISSIONS);
    public static final String INTERNAL_PATH_PREFIX = "/internal/";
    public static final String INTERNAL_PATH_PATTERN = "/internal/**";

    private InternalHeaders() {
    }
}
