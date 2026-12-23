package com.shopmcp.vendor.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.vendor.exception.ShopException;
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

    private static final String USER_ID = "firebase-uid-1";

    private final GatewayUserFilter filter = new GatewayUserFilter();
    private final CurrentUserResolver resolver = new CurrentUserResolver();

    @Test
    void headersBecomeAuthenticatedCurrentUser() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/vendors/me")
                .header(InternalHeaders.USER_ID, USER_ID)
                .header(InternalHeaders.USER_EMAIL, "asha.rao%2Bshop%40example.com")
                .header(InternalHeaders.USER_NAME, "Asha+R%C3%A3o")
                .header(InternalHeaders.USER_ROLES, "USER, VENDOR")
                .header(InternalHeaders.USER_PERMISSIONS, "vendors:read,orders:read")
                .build();

        Captured captured = run(request);

        CurrentUser user = captured.user().orElseThrow();
        assertThat(user.userId()).isEqualTo(USER_ID);
        assertThat(user.email()).isEqualTo("asha.rao+shop@example.com");
        assertThat(user.name()).isEqualTo("Asha Rão");
        assertThat(user.roles()).containsExactlyInAnyOrder("USER", "VENDOR");
        assertThat(user.isVendor()).isTrue();
        assertThat(user.hasPermission(Permission.VENDORS_READ)).isTrue();
        assertThat(user.hasPermission(Permission.ORDERS_READ)).isTrue();
        assertThat(captured.permissions()).containsExactlyInAnyOrder("vendors:read", "orders:read");
        assertThat(captured.authentication()).hasValueSatisfying(authentication -> {
            assertThat(authentication.isAuthenticated()).isTrue();
            assertThat(authentication.getName()).isEqualTo(USER_ID);
            assertThat(authentication.getAuthorities())
                    .extracting(GrantedAuthority::getAuthority)
                    .containsExactlyInAnyOrder("ROLE_USER", "ROLE_VENDOR");
        });
    }

    @Test
    void missingOptionalHeadersMeanNoRolesPermissionsEmailOrName() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/vendors/me")
                .header(InternalHeaders.USER_ID, USER_ID)
                .header(InternalHeaders.USER_ROLES, "")
                .header(InternalHeaders.USER_PERMISSIONS, " , ")
                .build();

        Captured captured = run(request);

        CurrentUser user = captured.user().orElseThrow();
        assertThat(user.email()).isNull();
        assertThat(user.name()).isNull();
        assertThat(user.roles()).isEmpty();
        assertThat(user.permissions()).isEmpty();
        assertThat(captured.permissions()).isEmpty();
        assertThat(captured.authentication()).hasValueSatisfying(authentication ->
                assertThat(authentication.getAuthorities()).isEmpty());
    }

    @Test
    void missingUserIdLeavesRequestAnonymousButKeepsPermissions() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/vendors")
                .header(InternalHeaders.USER_ROLES, "ADMIN")
                .header(InternalHeaders.USER_PERMISSIONS, "vendors:read")
                .build();

        Captured captured = run(request);

        assertThat(captured.user()).isEmpty();
        assertThat(captured.authentication()).isEmpty();
        assertThat(captured.permissions()).containsExactly("vendors:read");
    }

    @Test
    void blankUserIdIsAnonymous() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/vendors/me")
                .header(InternalHeaders.USER_ID, "   ")
                .header(InternalHeaders.USER_ROLES, "USER")
                .build();

        Captured captured = run(request);

        assertThat(captured.user()).isEmpty();
        assertThat(captured.permissions()).isEmpty();
    }

    @Test
    void currentUserFailsWithUnauthorizedWhenAnonymous() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/vendors/me"));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        WebFilterChain chain = ignored -> resolver.currentUser()
                .doOnError(failure::set)
                .onErrorResume(error -> Mono.empty())
                .then();

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

        assertThat(failure.get()).isInstanceOf(ShopException.class);
        assertThat(((ShopException) failure.get()).getCode()).isEqualTo("UNAUTHORIZED");
    }

    private Captured run(MockServerHttpRequest request) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicReference<Captured> captured = new AtomicReference<>();
        WebFilterChain chain = ignored -> Mono.zip(
                        resolver.optionalCurrentUser().map(Optional::of).defaultIfEmpty(Optional.empty()),
                        ReactiveSecurityContextHolder.getContext()
                                .mapNotNull(SecurityContext::getAuthentication)
                                .map(Optional::of)
                                .defaultIfEmpty(Optional.empty()),
                        resolver.permissions())
                .doOnNext(tuple -> captured.set(new Captured(tuple.getT1(), tuple.getT2(), tuple.getT3())))
                .then();

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();
        return captured.get();
    }

    private record Captured(Optional<CurrentUser> user, Optional<Authentication> authentication,
                            Set<String> permissions) {
    }
}
