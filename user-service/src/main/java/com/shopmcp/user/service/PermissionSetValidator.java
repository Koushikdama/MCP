package com.shopmcp.user.service;

import com.shopmcp.user.exception.FieldViolation;
import com.shopmcp.user.exception.InvalidPermissionException;
import com.shopmcp.user.security.Permission;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class PermissionSetValidator {

    private static final String FIELD = "permissions";
    private static final String NOT_IN_CATALOG = "not in the permission catalog";
    private static final String DUPLICATE = "duplicate permission";

    public Mono<List<String>> validate(List<String> permissions) {
        return Mono.defer(() -> {
            if (permissions.isEmpty()) {
                return Mono.error(new InvalidPermissionException("At least one permission is required.",
                        List.of(new FieldViolation(FIELD, "must contain at least one permission", permissions))));
            }
            List<FieldViolation> violations = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int index = 0; index < permissions.size(); index++) {
                String value = permissions.get(index);
                if (value == null || !Permission.isPermission(value)) {
                    violations.add(new FieldViolation(FIELD + "[" + index + "]", NOT_IN_CATALOG, value));
                } else if (!seen.add(value)) {
                    violations.add(new FieldViolation(FIELD + "[" + index + "]", DUPLICATE, value));
                }
            }
            if (!violations.isEmpty()) {
                return Mono.error(new InvalidPermissionException(
                        violations.size() + " permission value(s) are invalid.", violations));
            }
            return Mono.just(seen.stream().sorted().toList());
        });
    }
}
