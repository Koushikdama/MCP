package com.shopmcp.payment.security;

import com.shopmcp.payment.exception.ErrorCode;
import com.shopmcp.payment.exception.ShopException;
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
                .mapNotNull(Authentication::getPrincipal)
                .ofType(CurrentUser.class);
    }

    public Mono<String> currentUserId() {
        return currentUser().map(CurrentUser::userId);
    }

    public Mono<Set<String>> permissions() {
        return optionalCurrentUser()
                .map(CurrentUser::permissions)
                .defaultIfEmpty(Set.of());
    }

    public Mono<Boolean> hasPermission(Permission permission) {
        return permissions().map(granted -> granted.contains(permission.value()));
    }
}
