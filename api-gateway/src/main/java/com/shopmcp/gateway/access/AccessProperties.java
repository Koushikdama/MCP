package com.shopmcp.gateway.access;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.gateway.access")
public record AccessProperties(List<PermissionDefinition> permissionCatalog, List<RoleDefinition> roles,
                               List<AccessRule> rules) {

    public AccessProperties {
        permissionCatalog = copy(permissionCatalog);
        roles = copy(roles);
        rules = copy(rules);
    }

    public record PermissionDefinition(String id, String description, PermissionScope scope) {
    }

    public record RoleDefinition(String id, String name, String description, List<String> permissions) {

        public RoleDefinition {
            permissions = copy(permissions);
        }
    }

    public record AccessRule(String id, List<String> methods, List<String> paths, AccessLevel access,
                             List<String> anyOf) {

        public AccessRule {
            methods = copy(methods);
            paths = copy(paths);
            access = access == null ? AccessLevel.PERMISSION : access;
            anyOf = copy(anyOf);
        }
    }

    private static <T> List<T> copy(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
