package com.shopmcp.user.entity;

import com.shopmcp.user.security.SystemRole;
import java.util.Map;

public final class SystemRoles {

    public static final String SYSTEM_ACTOR = "SYSTEM";

    private static final Map<SystemRole, String> IDS = Map.of(
            SystemRole.USER, "00000000-0000-4000-8000-000000000001",
            SystemRole.VENDOR, "00000000-0000-4000-8000-000000000002",
            SystemRole.ADMIN, "00000000-0000-4000-8000-000000000003");

    private static final Map<SystemRole, String> DESCRIPTIONS = Map.of(
            SystemRole.USER, "Every signed-up customer. No catalog permissions",
            SystemRole.VENDOR, "Approved seller. Granted by vendor-service on approval",
            SystemRole.ADMIN, "Platform administrator. All permissions plus role management");

    private SystemRoles() {
    }

    public static String id(SystemRole role) {
        return IDS.get(role);
    }

    public static String description(SystemRole role) {
        return DESCRIPTIONS.get(role);
    }
}
