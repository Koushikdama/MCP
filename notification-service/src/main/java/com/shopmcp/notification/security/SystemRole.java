package com.shopmcp.notification.security;

import java.util.Set;

public enum SystemRole {

    USER,
    VENDOR,
    ADMIN;

    public static final String AUTHORITY_PREFIX = "ROLE_";
    private static final Set<String> RESERVED_NAMES = Set.of("USER", "VENDOR", "ADMIN", "SYSTEM", "ANONYMOUS");

    public String authority() {
        return AUTHORITY_PREFIX + name();
    }

    public static boolean isSystemRole(String name) {
        return USER.name().equals(name) || VENDOR.name().equals(name) || ADMIN.name().equals(name);
    }

    public static boolean isReservedName(String name) {
        return RESERVED_NAMES.contains(name);
    }
}
