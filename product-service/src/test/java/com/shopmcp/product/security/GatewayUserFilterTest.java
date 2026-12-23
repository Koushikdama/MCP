package com.shopmcp.product.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class GatewayUserFilterTest {

    private final GatewayUserFilter filter = new GatewayUserFilter();
    private final CurrentUserResolver resolver = new CurrentUserResolver();

    @Test
    void headersBecomeAuthenticatedCurrentUser() {
        Captured captured = run(MockServerHttpRequest.get("/api/products")
                .header(GatewayHeaders.USER_ID, "user-1")
                .header(GatewayHeaders.USER_EMAIL, "asha%2Bshop%40example.com")
                .header(GatewayHeaders.USER_NAME, "Asha+K%C3%BCmar")
                .header(GatewayHeaders.USER_ROLES, "USER, VENDOR")
                .header(GatewayHeaders.USER_PERMISSIONS, "orders:read, users:read"));

        CurrentUser user = captured.user().orElseThrow();
        assertThat(user.userId()).isEqualTo("user-1");
        assertThat(user.email()).isEqualTo("asha+shop@example.com");
        assertThat(user.name()).isEqualTo("Asha Kümar");
        assertThat(user.roles()).containsExactlyInAnyOrder("USER", "VENDOR");
        assertThat(user.isVendor()).isTrue();
        assertThat(user.permissions()).containsExactlyInAnyOrder("orders:read", "users:read");
        assertThat(captured.permissions()).containsExactlyInAnyOrder("orders:read", "users:read");
        Authentication authentication = captured.authentication().orElseThrow();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo("user-1");
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_VENDOR");
    }

    @Test
    void emptyRolesAndPermissionsMeanNoAuthorities() {
        Captured captured = run(MockServerHttpRequest.get("/api/products")
                .header(GatewayHeaders.USER_ID, "user-2")
                .header(GatewayHeaders.USER_ROLES, "")
                .header(GatewayHeaders.USER_PERMISSIONS, ""));

        CurrentUser user = captured.user().orElseThrow();
        assertThat(user.email()).isNull();
        assertThat(user.name()).isNull();
        assertThat(user.roles()).isEmpty();
        assertThat(user.permissions()).isEmpty();
        assertThat(captured.authentication().orElseThrow().getAuthorities()).isEmpty();
    }

    @Test
    void adminRoleCarriesOnlyForwardedPermissions() {
        Captured captured = run(MockServerHttpRequest.get("/api/products")
                .header(GatewayHeaders.USER_ID, "admin-1")
                .header(GatewayHeaders.USER_ROLES, "USER,ADMIN"));

        CurrentUser user = captured.user().orElseThrow();
        assertThat(user.isAdmin()).isTrue();
        assertThat(user.hasPermission(Permission.PRODUCTS_MODERATE)).isFalse();
    }

    @Test
    void missingUserIdIsAnonymous() {
        Captured captured = run(MockServerHttpRequest.get("/api/products")
                .header(GatewayHeaders.USER_ID, " ")
                .header(GatewayHeaders.USER_ROLES, "ADMIN"));

        assertThat(captured.user()).isEmpty();
        assertThat(captured.authentication()).isEmpty();
        assertThat(captured.permissions()).isEmpty();
    }

    private Captured run(MockServerHttpRequest.BaseBuilder<?> request) {
        AtomicReference<Captured> captured = new AtomicReference<>();
        WebFilterChain chain = exchange -> Mono.zip(
                        resolver.optionalCurrentUser().map(Optional::of).defaultIfEmpty(Optional.empty()),
                        ReactiveSecurityContextHolder.getContext().map(SecurityContext::getAuthentication)
                                .map(Optional::of).defaultIfEmpty(Optional.empty()),
                        resolver.permissions())
                .doOnNext(tuple -> captured.set(new Captured(tuple.getT1(), tuple.getT2(), tuple.getT3())))
                .then();
        StepVerifier.create(filter.filter(MockServerWebExchange.from(request), chain)).verifyComplete();
        return captured.get();
    }

    private record Captured(Optional<CurrentUser> user, Optional<Authentication> authentication,
                            Set<String> permissions) {
    }
}
