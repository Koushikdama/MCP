package com.shopmcp.gateway.access;

import java.util.List;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;

public record CompiledRule(String id, Set<HttpMethod> methods, List<PathPattern> paths, AccessLevel access,
                           Set<String> anyOf) {

    public CompiledRule {
        methods = Set.copyOf(methods);
        paths = List.copyOf(paths);
        anyOf = Set.copyOf(anyOf);
    }

    public boolean matches(HttpMethod method, PathContainer path) {
        return (methods.isEmpty() || methods.contains(method))
                && paths.stream().anyMatch(pattern -> pattern.matches(path));
    }

    public boolean allows(Set<String> permissions) {
        return anyOf.stream().anyMatch(permissions::contains);
    }
}
