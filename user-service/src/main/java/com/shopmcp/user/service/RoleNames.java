package com.shopmcp.user.service;

import com.shopmcp.user.security.SystemRole;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

public final class RoleNames {

    private RoleNames() {
    }

    public static String normalize(String role) {
        return role.trim().toUpperCase(Locale.ROOT);
    }

    public static List<String> ordered(Collection<String> roles) {
        Stream<String> system = Arrays.stream(SystemRole.values()).map(SystemRole::name).filter(roles::contains);
        Stream<String> custom = roles.stream()
                .filter(role -> !SystemRole.isSystemRole(role))
                .distinct()
                .sorted(Comparator.naturalOrder());
        return Stream.concat(system, custom).toList();
    }

    public static List<String> with(Collection<String> roles, String role) {
        return ordered(Stream.concat(roles.stream(), Stream.of(role)).toList());
    }

    public static List<String> without(Collection<String> roles, String role) {
        return ordered(roles.stream().filter(existing -> !existing.equals(role)).toList());
    }
}
