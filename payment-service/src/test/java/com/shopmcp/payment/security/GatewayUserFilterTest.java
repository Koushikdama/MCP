package com.shopmcp.payment.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.payment.GatewayUsers;
import com.shopmcp.payment.exception.ErrorCode;
import com.shopmcp.payment.exception.ShopException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class GatewayUserFilterTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";

    private final GatewayUserFilter filter = new GatewayUserFilter();
    private final CurrentUserResolver resolver = new CurrentUserResolver();

    @Test
    void headersBecomeTheCurrentUserWithDecodedProfile() {
        Consumer<HttpHeaders> headers = GatewayUsers.headers(USER_ID, List.of("USER", " VENDOR "),
                List.of("payments:read", " orders:read "))
                .andThen(GatewayUsers.profile("asha+shop@example.com", "Asha Rāo"));

        CurrentUser user = resolve(headers).orElseThrow();

        assertThat(user.userId()).isEqualTo(USER_ID);
        assertThat(user.email()).isEqualTo("asha+shop@example.com");
        assertThat(user.name()).isEqualTo("Asha Rāo");
        assertThat(user.roles()).containsExactlyInAnyOrder("USER", "VENDOR");
        assertThat(user.permissions()).containsExactlyInAnyOrder("payments:read", "orders:read");
        assertThat(user.isVendor()).isTrue();
        assertThat(user.isAdmin()).isFalse();
        assertThat(user.hasPermission(Permission.PAYMENTS_READ)).isTrue();
    }

    @Test
    void rolesBecomeRoleAuthoritiesAndTheUserIdIsTheName() {
        Authentication authentication = authenticate(GatewayUsers.headers(USER_ID, List.of("USER", "ADMIN"),
                List.of("payments:read"))).orElseThrow();

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo(USER_ID);
        assertThat(authentication.getPrincipal()).isInstanceOf(CurrentUser.class);
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_ADMIN");
    }

    @Test
    void emptyRolesAndPermissionsMeanNoAuthoritiesAndNoProfile() {
        Consumer<HttpHeaders> headers = GatewayUsers.headers(USER_ID, List.of(), List.of());

        CurrentUser user = resolve(headers).orElseThrow();

        assertThat(user.roles()).isEmpty();
        assertThat(user.permissions()).isEmpty();
        assertThat(user.email()).isNull();
        assertThat(user.name()).isNull();
        assertThat(user.hasPermission(Permission.PAYMENTS_READ)).isFalse();
        assertThat(authenticate(headers).orElseThrow().getAuthorities()).isEmpty();
    }

    @Test
    void adminRoleCarriesNoImplicitPermissions() {
        CurrentUser user = resolve(GatewayUsers.headers(USER_ID, List.of("USER", "ADMIN"), List.of()))
                .orElseThrow();

        assertThat(user.isAdmin()).isTrue();
        assertThat(user.hasPermission(Permission.PAYMENTS_READ)).isFalse();
    }

    @Test
    void missingUserIdIsAnonymousEvenWithPermissions() {
        Consumer<HttpHeaders> headers = h -> {
            h.set(GatewayHeaders.USER_ROLES, "ADMIN");
            h.set(GatewayHeaders.USER_PERMISSIONS, "payments:read");
        };

        assertThat(resolve(headers)).isEmpty();
        assertThat(authenticate(headers)).isEmpty();
        assertThat(run(headers, resolver.permissions())).contains(Set.of());
    }

    @Test
    void blankUserIdIsAnonymous() {
        assertThat(resolve(h -> h.set(GatewayHeaders.USER_ID, "  "))).isEmpty();
    }

    @Test
    void currentUserIsUnauthorizedWithoutAUserId() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/payments"));
        AtomicReference<Throwable> failure = new AtomicReference<>();

        StepVerifier.create(filter.filter(exchange, ignored -> resolver.currentUser()
                        .doOnError(failure::set)
                        .onErrorResume(error -> Mono.empty())
                        .then()))
                .verifyComplete();

        assertThat(failure.get()).isInstanceOfSatisfying(ShopException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED.name()));
    }

    @Test
    void permissionsComeFromTheGatewayHeader() {
        Consumer<HttpHeaders> headers = GatewayUsers.user(USER_ID, "payments:read");

        assertThat(run(headers, resolver.hasPermission(Permission.PAYMENTS_READ))).contains(true);
        assertThat(run(headers, resolver.hasPermission(Permission.ORDERS_READ))).contains(false);
        assertThat(run(headers, resolver.currentUserId())).contains(USER_ID);
    }

    private Optional<CurrentUser> resolve(Consumer<HttpHeaders> headers) {
        return run(headers, resolver.optionalCurrentUser());
    }

    private Optional<Authentication> authenticate(Consumer<HttpHeaders> headers) {
        return run(headers, ReactiveSecurityContextHolder.getContext().mapNotNull(SecurityContext::getAuthentication));
    }

    private <T> Optional<T> run(Consumer<HttpHeaders> headers, Mono<T> probe) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get("/api/payments");
        HttpHeaders values = new HttpHeaders();
        headers.accept(values);
        request.headers(values);
        AtomicReference<T> seen = new AtomicReference<>();
        StepVerifier.create(filter.filter(MockServerWebExchange.from(request),
                        ignored -> probe.doOnNext(seen::set).then()))
                .verifyComplete();
        return Optional.ofNullable(seen.get());
    }
}
