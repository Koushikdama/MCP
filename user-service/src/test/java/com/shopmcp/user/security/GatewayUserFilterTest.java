package com.shopmcp.user.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.user.config.WebSupportConfig;
import com.shopmcp.user.exception.ErrorCode;
import com.shopmcp.user.exception.ShopException;
import com.shopmcp.user.support.GatewayUsers;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@SpringBootTest(classes = GatewayUserFilterTest.TestApplication.class)
@AutoConfigureWebTestClient
class GatewayUserFilterTest {

    private static final String ME_PATH = "/samples/me";
    private static final String ORDERS_PATH = "/samples/orders";
    private static final String ADMIN_PATH = "/samples/admin";
    private static final String AUTHORITIES_PATH = "/samples/authorities";
    private static final String PROBLEM_CODE = "$.code";

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void headersBecomeTheCurrentUser() {
        webTestClient.get().uri(ME_PATH)
                .header(GatewayHeaders.USER_ID, "user-1")
                .header(GatewayHeaders.USER_EMAIL, GatewayUsers.encoded("asha+shop@example.com"))
                .header(GatewayHeaders.USER_NAME, GatewayUsers.encoded("Asha Rāo"))
                .header(GatewayHeaders.USER_ROLES, "USER, VENDOR")
                .header(GatewayHeaders.USER_PERMISSIONS, "orders:read,users:read")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo("user-1")
                .jsonPath("$.email").isEqualTo("asha+shop@example.com")
                .jsonPath("$.name").isEqualTo("Asha Rāo")
                .jsonPath("$.roles").isEqualTo(List.of("USER", "VENDOR"))
                .jsonPath("$.permissions").isEqualTo(List.of("orders:read", "users:read"));
    }

    @Test
    void emptyRolesAndPermissionsAreEmptySets() {
        webTestClient.get().uri(ME_PATH)
                .header(GatewayHeaders.USER_ID, "user-2")
                .header(GatewayHeaders.USER_ROLES, "")
                .header(GatewayHeaders.USER_PERMISSIONS, "")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo("user-2")
                .jsonPath("$.email").doesNotExist()
                .jsonPath("$.name").doesNotExist()
                .jsonPath("$.roles").isEmpty()
                .jsonPath("$.permissions").isEmpty();
    }

    @Test
    void missingUserIdIsAnonymous() {
        webTestClient.get().uri(ME_PATH)
                .header(GatewayHeaders.USER_ROLES, "ADMIN")
                .header(GatewayHeaders.USER_PERMISSIONS, "orders:read")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void blankUserIdIsAnonymous() {
        webTestClient.get().uri(ME_PATH)
                .header(GatewayHeaders.USER_ID, "  ")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void permissionsHeaderDrivesTheDecision() {
        webTestClient.get().uri(ORDERS_PATH)
                .headers(GatewayUsers.staff("staff-1", "SUPPORT_AGENT", List.of("orders:read")))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("orders-ok");
        webTestClient.get().uri(ORDERS_PATH)
                .headers(GatewayUsers.staff("staff-1", "SUPPORT_AGENT", List.of("users:read")))
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("FORBIDDEN");
    }

    @Test
    void rolesBecomeRoleAuthorities() {
        webTestClient.get().uri(AUTHORITIES_PATH)
                .headers(GatewayUsers.staff("staff-1", "SUPPORT_AGENT", List.of("orders:read")))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.name").isEqualTo("staff-1")
                .jsonPath("$.authorities").isEqualTo(List.of("ROLE_SUPPORT_AGENT", "ROLE_USER"));
    }

    @Test
    void roleRulesUseTheProblemDetailHandlers() {
        webTestClient.get().uri(ADMIN_PATH)
                .headers(GatewayUsers.admin("admin-1"))
                .exchange()
                .expectStatus().isOk();
        webTestClient.get().uri(ADMIN_PATH)
                .headers(GatewayUsers.user("user-1"))
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("FORBIDDEN");
        webTestClient.get().uri(ADMIN_PATH)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void currentUserIsParsedFromHeaders() {
        HttpHeaders headers = new HttpHeaders();
        GatewayUsers.headers("user-3", List.of("USER"), List.of()).accept(headers);
        headers.set(GatewayHeaders.USER_NAME, "100%");

        Optional<CurrentUser> user = GatewayUserFilter.currentUser(headers);

        assertThat(user).hasValueSatisfying(current -> {
            assertThat(current.userId()).isEqualTo("user-3");
            assertThat(current.email()).isEqualTo("user-3@example.com");
            assertThat(current.name()).isEqualTo("100%");
            assertThat(current.roles()).containsExactly("USER");
            assertThat(current.permissions()).isEmpty();
        });
        assertThat(GatewayUserFilter.currentUser(new HttpHeaders())).isEmpty();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({WebSupportConfig.class, SecuritySupportConfig.class, TestApplication.SampleController.class})
    static class TestApplication {

        @Bean
        SecurityWebFilterChain testSecurity(ServerHttpSecurity http, ShopSecurity shopSecurity) {
            return shopSecurity.statelessGatewayTrust(http)
                    .authorizeExchange(exchange -> exchange
                            .pathMatchers(ADMIN_PATH).hasRole(SystemRole.ADMIN.name())
                            .anyExchange().permitAll())
                    .build();
        }

        @RestController
        static class SampleController {

            private final CurrentUserResolver currentUserResolver;

            SampleController(CurrentUserResolver currentUserResolver) {
                this.currentUserResolver = currentUserResolver;
            }

            @GetMapping(ME_PATH)
            Mono<CurrentUserView> me() {
                return currentUserResolver.currentUser().map(CurrentUserView::of);
            }

            @GetMapping(ORDERS_PATH)
            Mono<String> orders() {
                return currentUserResolver.hasPermission(Permission.ORDERS_READ)
                        .flatMap(allowed -> allowed
                                ? Mono.just("orders-ok")
                                : Mono.error(new ShopException(ErrorCode.FORBIDDEN, "Missing permission.")));
            }

            @GetMapping(ADMIN_PATH)
            Mono<String> admin() {
                return Mono.just("admin-ok");
            }

            @GetMapping(AUTHORITIES_PATH)
            Mono<Map<String, Object>> authorities() {
                return ReactiveSecurityContextHolder.getContext()
                        .map(SecurityContext::getAuthentication)
                        .map(authentication -> Map.of("name", authentication.getName(),
                                "authorities", authentication.getAuthorities().stream()
                                        .map(GrantedAuthority::getAuthority)
                                        .sorted()
                                        .toList()));
            }
        }

        record CurrentUserView(String userId, String email, String name, List<String> roles,
                               List<String> permissions) {

            static CurrentUserView of(CurrentUser user) {
                return new CurrentUserView(user.userId(), user.email(), user.name(),
                        user.roles().stream().sorted().toList(), user.permissions().stream().sorted().toList());
            }
        }
    }
}
