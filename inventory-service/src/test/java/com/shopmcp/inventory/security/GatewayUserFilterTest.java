package com.shopmcp.inventory.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.inventory.exception.ShopException;
import com.shopmcp.inventory.support.GatewayUser;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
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

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String USER_ID = "user-1";

    private final GatewayUserFilter filter = new GatewayUserFilter();
    private final CurrentUserResolver resolver = new CurrentUserResolver();

    @Test
    void headersBecomeTheAuthenticatedCurrentUser() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_ID, USER_ID)
                .header(InternalHeaders.USER_EMAIL, GatewayUser.encode("asha+shop@example.com"))
                .header(InternalHeaders.USER_NAME, GatewayUser.encode("Asha Rāo, Jr."))
                .header(InternalHeaders.USER_ROLES, "USER, VENDOR")
                .header(InternalHeaders.USER_PERMISSIONS, "store:manage,inventory:read")
                .build();

        Authentication authentication = authenticationFor(request).orElseThrow();

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(USER_ID);
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_VENDOR");
        assertThat(authentication.getPrincipal()).isInstanceOfSatisfying(CurrentUser.class, user -> {
            assertThat(user.userId()).isEqualTo(USER_ID);
            assertThat(user.email()).isEqualTo("asha+shop@example.com");
            assertThat(user.name()).isEqualTo("Asha Rāo, Jr.");
            assertThat(user.roles()).containsExactlyInAnyOrder("USER", "VENDOR");
            assertThat(user.permissions()).containsExactlyInAnyOrder("store:manage", "inventory:read");
            assertThat(user.isVendor()).isTrue();
            assertThat(user.hasPermission(Permission.INVENTORY_READ)).isTrue();
        });
    }

    @Test
    void emptyRolesAndPermissionsGrantNothing() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_ID, USER_ID)
                .header(InternalHeaders.USER_ROLES, "")
                .header(InternalHeaders.USER_PERMISSIONS, " , ")
                .build();

        Authentication authentication = authenticationFor(request).orElseThrow();

        assertThat(authentication.getAuthorities()).isEmpty();
        assertThat(authentication.getPrincipal()).isInstanceOfSatisfying(CurrentUser.class, user -> {
            assertThat(user.email()).isNull();
            assertThat(user.name()).isNull();
            assertThat(user.roles()).isEmpty();
            assertThat(user.permissions()).isEmpty();
        });
    }

    @Test
    void adminRoleCarriesNoImplicitPermissions() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_ID, USER_ID)
                .header(InternalHeaders.USER_ROLES, "USER,ADMIN")
                .build();

        assertThat(authenticationFor(request).orElseThrow().getPrincipal())
                .isInstanceOfSatisfying(CurrentUser.class, user -> {
                    assertThat(user.isAdmin()).isTrue();
                    assertThat(user.hasPermission(Permission.INVENTORY_READ)).isFalse();
                });
    }

    @Test
    void missingOrBlankUserIdIsAnonymous() {
        MockServerHttpRequest missing = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_PERMISSIONS, "inventory:read")
                .header(InternalHeaders.USER_ROLES, "ADMIN")
                .build();
        MockServerHttpRequest blank = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_ID, "  ")
                .header(InternalHeaders.USER_PERMISSIONS, "inventory:read")
                .build();

        assertThat(authenticationFor(missing)).isEmpty();
        assertThat(authenticationFor(blank)).isEmpty();
    }

    @Test
    void resolverReadsTheUserAndPermissionsFromTheFilter() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_ID, USER_ID)
                .header(InternalHeaders.USER_PERMISSIONS, "inventory:read")
                .build();
        AtomicReference<String> userId = new AtomicReference<>();
        AtomicReference<Boolean> canRead = new AtomicReference<>();
        AtomicReference<Boolean> canReadOrders = new AtomicReference<>();
        WebFilterChain chain = exchange -> resolver.currentUserId().doOnNext(userId::set)
                .then(resolver.hasPermission(Permission.INVENTORY_READ).doOnNext(canRead::set))
                .then(resolver.hasPermission(Permission.ORDERS_READ).doOnNext(canReadOrders::set))
                .then();

        StepVerifier.create(filter.filter(MockServerWebExchange.from(request), chain)).expectComplete().verify(TIMEOUT);

        assertThat(userId.get()).isEqualTo(USER_ID);
        assertThat(canRead.get()).isTrue();
        assertThat(canReadOrders.get()).isFalse();
    }

    @Test
    void resolverRejectsAnonymousCallersWithUnauthorized() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/inventory")
                .header(InternalHeaders.USER_PERMISSIONS, "inventory:read")
                .build();
        AtomicReference<Boolean> canRead = new AtomicReference<>();
        WebFilterChain chain = exchange -> resolver.hasPermission(Permission.INVENTORY_READ).doOnNext(canRead::set)
                .then(resolver.currentUser())
                .then();

        StepVerifier.create(filter.filter(MockServerWebExchange.from(request), chain))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOfSatisfying(ShopException.class,
                        shop -> {
                            assertThat(shop.getCode()).isEqualTo("UNAUTHORIZED");
                            assertThat(shop.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                        }))
                .verify(TIMEOUT);
        assertThat(canRead.get()).isFalse();
    }

    private Optional<Authentication> authenticationFor(MockServerHttpRequest request) {
        AtomicReference<Authentication> seen = new AtomicReference<>();
        WebFilterChain chain = exchange -> ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .doOnNext(seen::set)
                .then(Mono.empty());

        StepVerifier.create(filter.filter(MockServerWebExchange.from(request), chain)).expectComplete().verify(TIMEOUT);
        return Optional.ofNullable(seen.get());
    }
}
