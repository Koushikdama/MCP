package com.shopmcp.vendor.security;

import com.shopmcp.vendor.exception.ErrorCode;
import com.shopmcp.vendor.exception.ShopException;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;

public class CurrentUserResolver {

    public Mono<CurrentUser> currentUser() {
        return optionalCurrentUser()
                .switchIfEmpty(Mono.error(() -> new ShopException(ErrorCode.UNAUTHORIZED, "Authentication is required.")));
    }

    public Mono<CurrentUser> optionalCurrentUser() {
        return ReactiveSecurityContextHolder.getContext()
                .mapNotNull(SecurityContext::getAuthentication)
                .filter(Authentication::isAuthenticated)
                .mapNotNull(Authentication::getPrincipal)
                .ofType(CurrentUser.class);
    }

    public Mono<String> currentUserId() {
        return currentUser().map(CurrentUser::userId);
    }

    public Mono<Set<String>> permissions() {
        return GatewayPermissions.current();
    }

    public Mono<Boolean> hasPermission(Permission permission) {
        return permissions().map(granted -> granted.contains(permission.value()));
    }
}
