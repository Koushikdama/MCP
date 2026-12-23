package com.shopmcp.order.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.order.config.WebSupportConfig;
import com.shopmcp.order.exception.ErrorCode;
import com.shopmcp.order.exception.ShopException;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@SpringBootTest(classes = GatewayUserFilterTest.TestApplication.class)
@AutoConfigureWebTestClient
class GatewayUserFilterTest {

    private static final String ME_PATH = "/api/samples/me";
    private static final String AUTHORITIES_PATH = "/api/samples/authorities";
    private static final String ORDERS_READ_PATH = "/api/samples/orders-read";
    private static final String INTERNAL_PATH = "/internal/samples";

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void resolvesEveryForwardedHeader() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(UserHeaders.USER_ID, "user-1");
        headers.set(UserHeaders.USER_EMAIL, "asha%2Bshop%40example.com");
        headers.set(UserHeaders.USER_NAME, "Asha+R%C3%A3o");
        headers.set(UserHeaders.USER_ROLES, "USER, VENDOR");
        headers.set(UserHeaders.USER_PERMISSIONS, "orders:read,users:read");

        Optional<CurrentUser> user = GatewayUserFilter.resolve(headers);

        assertThat(user).hasValueSatisfying(resolved -> {
            assertThat(resolved.userId()).isEqualTo("user-1");
            assertThat(resolved.email()).isEqualTo("asha+shop@example.com");
            assertThat(resolved.name()).isEqualTo("Asha Rão");
            assertThat(resolved.roles()).containsExactlyInAnyOrder("USER", "VENDOR");
            assertThat(resolved.isVendor()).isTrue();
            assertThat(resolved.hasPermission(Permission.ORDERS_READ)).isTrue();
            assertThat(resolved.hasPermission(Permission.USERS_READ)).isTrue();
        });
    }

    @Test
    void emptyRolesAndPermissionsResolveToEmptySets() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(UserHeaders.USER_ID, "user-2");
        headers.set(UserHeaders.USER_ROLES, "");
        headers.set(UserHeaders.USER_PERMISSIONS, " , ");

        Optional<CurrentUser> user = GatewayUserFilter.resolve(headers);

        assertThat(user).hasValueSatisfying(resolved -> {
            assertThat(resolved.email()).isNull();
            assertThat(resolved.name()).isNull();
            assertThat(resolved.roles()).isEmpty();
            assertThat(resolved.permissions()).isEmpty();
        });
    }

    @Test
    void missingOrBlankUserIdIsAnonymous() {
        HttpHeaders blank = new HttpHeaders();
        blank.set(UserHeaders.USER_ID, " ");
        blank.set(UserHeaders.USER_PERMISSIONS, "orders:read");

        assertThat(GatewayUserFilter.resolve(new HttpHeaders())).isEmpty();
        assertThat(GatewayUserFilter.resolve(blank)).isEmpty();
    }

    @Test
    void adminRoleCarriesNoImplicitPermissions() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(UserHeaders.USER_ID, "admin-1");
        headers.set(UserHeaders.USER_ROLES, "USER,ADMIN");

        assertThat(GatewayUserFilter.resolve(headers)).hasValueSatisfying(user -> {
            assertThat(user.isAdmin()).isTrue();
            assertThat(user.permissions()).isEmpty();
        });
    }

    @Test
    void authenticationGrantsRoleAuthoritiesOnly() {
        GatewayAuthentication authentication = new GatewayAuthentication(new CurrentUser("user-1", null, null,
                Set.of("USER", "SUPPORT_AGENT"), Set.of("orders:read")));

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo("user-1");
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_SUPPORT_AGENT");
    }

    @Test
    void forwardedHeadersBecomeTheCurrentUser() {
        webTestClient.get().uri(ME_PATH)
                .header(UserHeaders.USER_ID, "user-1")
                .header(UserHeaders.USER_EMAIL, "asha%40example.com")
                .header(UserHeaders.USER_NAME, "Asha%20Rao")
                .header(UserHeaders.USER_ROLES, "USER")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo("user-1")
                .jsonPath("$.email").isEqualTo("asha@example.com")
                .jsonPath("$.name").isEqualTo("Asha Rao")
                .jsonPath("$.roles[0]").isEqualTo("USER");
    }

    @Test
    void forwardedRolesBecomeAuthorities() {
        webTestClient.get().uri(AUTHORITIES_PATH)
                .header(UserHeaders.USER_ID, "user-1")
                .header(UserHeaders.USER_ROLES, "VENDOR")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("ROLE_VENDOR");
    }

    @Test
    void missingUserIdIsUnauthorizedOnAProtectedEndpoint() {
        webTestClient.get().uri(ME_PATH)
                .header(UserHeaders.USER_ROLES, "ADMIN")
                .header(UserHeaders.USER_PERMISSIONS, "orders:read")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void permissionsHeaderGrantsAccess() {
        webTestClient.get().uri(ORDERS_READ_PATH)
                .header(UserHeaders.USER_ID, "user-1")
                .header(UserHeaders.USER_PERMISSIONS, "orders:read")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("allowed");
    }

    @Test
    void missingPermissionIsForbidden() {
        webTestClient.get().uri(ORDERS_READ_PATH)
                .header(UserHeaders.USER_ID, "user-1")
                .header(UserHeaders.USER_PERMISSIONS, "users:read")
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void internalEndpointsNeedNoToken() {
        webTestClient.get().uri(INTERNAL_PATH)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("internal-ok");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({WebSupportConfig.class, SecuritySupportConfig.class, SecurityConfig.class,
            TestApplication.SampleController.class})
    static class TestApplication {

        @RestController
        static class SampleController {

            private final CurrentUserResolver resolver;

            SampleController(CurrentUserResolver resolver) {
                this.resolver = resolver;
            }

            @GetMapping(ME_PATH)
            Mono<CurrentUser> me() {
                return resolver.currentUser();
            }

            @GetMapping(AUTHORITIES_PATH)
            Mono<String> authorities() {
                return ReactiveSecurityContextHolder.getContext()
                        .map(SecurityContext::getAuthentication)
                        .map(authentication -> String.join(",", authentication.getAuthorities().stream()
                                .map(GrantedAuthority::getAuthority)
                                .sorted()
                                .toList()));
            }

            @GetMapping(ORDERS_READ_PATH)
            Mono<String> ordersRead() {
                return resolver.hasPermission(Permission.ORDERS_READ)
                        .flatMap(granted -> granted
                                ? Mono.just("allowed")
                                : Mono.error(new ShopException(ErrorCode.FORBIDDEN, "Not allowed.")));
            }

            @GetMapping(INTERNAL_PATH)
            Mono<String> internal() {
                return Mono.just("internal-ok");
            }
        }
    }
}
