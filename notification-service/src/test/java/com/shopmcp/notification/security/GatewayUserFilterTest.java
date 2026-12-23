package com.shopmcp.notification.security;

import com.shopmcp.notification.config.WebSupportConfig;
import com.shopmcp.notification.exception.ErrorCode;
import com.shopmcp.notification.exception.ShopException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@SpringBootTest(classes = GatewayUserFilterTest.TestApplication.class)
@AutoConfigureWebTestClient
class GatewayUserFilterTest {

    private static final String ME_PATH = "/api/samples/me";
    private static final String ORDERS_PATH = "/api/samples/orders";
    private static final String ADMIN_PATH = "/api/samples/admin";
    private static final String PERMISSIONS_PATH = "/api/samples/permissions";
    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void headersBecomeCurrentUserWithDecodedEmailAndName() {
        webTestClient.get().uri(ME_PATH)
                .headers(GatewayTestHeaders.user(USER_ID, "asha+shop@example.com", "Asha Rao Ñ", "USER, VENDOR",
                        "orders:read, users:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.email").isEqualTo("asha+shop@example.com")
                .jsonPath("$.name").isEqualTo("Asha Rao Ñ")
                .jsonPath("$.roles").isEqualTo("USER,VENDOR")
                .jsonPath("$.permissions").isEqualTo("orders:read,users:read")
                .jsonPath("$.vendor").isEqualTo(true)
                .jsonPath("$.authorities").isEqualTo("ROLE_USER,ROLE_VENDOR");
    }

    @Test
    void emptyRolesAndPermissionsMeanNone() {
        webTestClient.get().uri(ME_PATH)
                .headers(GatewayTestHeaders.user(USER_ID, "asha@example.com", "Asha", "", ""))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.roles").isEqualTo("")
                .jsonPath("$.permissions").isEqualTo("")
                .jsonPath("$.authorities").isEqualTo("");
    }

    @Test
    void onlyUserIdIsRequired() {
        webTestClient.get().uri(ME_PATH)
                .headers(headers -> headers.set(GatewayHeaders.USER_ID, USER_ID))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.email").doesNotExist()
                .jsonPath("$.name").doesNotExist();
    }

    @Test
    void missingUserIdIsAnonymousAndUnauthorized() {
        webTestClient.get().uri(ME_PATH)
                .headers(GatewayTestHeaders.permissions("orders:read"))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void blankUserIdIsAnonymous() {
        webTestClient.get().uri(ME_PATH)
                .headers(headers -> headers.set(GatewayHeaders.USER_ID, "  "))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void permissionHeaderGrantsAccess() {
        webTestClient.get().uri(ORDERS_PATH)
                .headers(GatewayTestHeaders.user(USER_ID, "asha@example.com", "Asha", "USER", "orders:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("orders");
    }

    @Test
    void missingPermissionIsForbidden() {
        webTestClient.get().uri(ORDERS_PATH)
                .headers(GatewayTestHeaders.user(USER_ID, "asha@example.com", "Asha", "USER", "users:read"))
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void roleAuthorityDrivesAccessRules() {
        webTestClient.get().uri(ADMIN_PATH)
                .headers(GatewayTestHeaders.user(USER_ID, "ADMIN"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("admin");
    }

    @Test
    void missingRoleIsForbiddenByAccessRules() {
        webTestClient.get().uri(ADMIN_PATH)
                .headers(GatewayTestHeaders.user(USER_ID, "USER"))
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void anonymousCallerIsUnauthorizedByAccessRules() {
        webTestClient.get().uri(ADMIN_PATH)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void permissionsAreExposedWithoutAUser() {
        webTestClient.get().uri(PERMISSIONS_PATH)
                .headers(GatewayTestHeaders.permissions("orders:read, users:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("orders:read,users:read");
    }

    @Test
    void noPermissionsHeaderMeansNone() {
        webTestClient.get().uri(PERMISSIONS_PATH)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("none");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableWebFluxSecurity
    @Import({WebSupportConfig.class, SecuritySupportConfig.class, TestApplication.SampleController.class})
    static class TestApplication {

        @Bean
        SecurityWebFilterChain testSecurity(ServerHttpSecurity http, ShopSecurity shopSecurity) {
            return shopSecurity.stateless(http)
                    .authorizeExchange(exchange -> exchange
                            .pathMatchers(ADMIN_PATH).hasRole(SystemRole.ADMIN.name())
                            .anyExchange().permitAll())
                    .build();
        }

        @RestController
        static class SampleController {

            private final CurrentUserResolver resolver;

            SampleController(CurrentUserResolver resolver) {
                this.resolver = resolver;
            }

            @GetMapping(ME_PATH)
            Mono<Map<String, Object>> me() {
                return resolver.currentUser().flatMap(user -> ReactiveSecurityContextHolder.getContext()
                        .map(context -> describe(user, sorted(context.getAuthentication().getAuthorities().stream()
                                .map(GrantedAuthority::getAuthority)
                                .toList()))));
            }

            @GetMapping(ORDERS_PATH)
            Mono<String> orders() {
                return resolver.currentUser()
                        .flatMap(user -> resolver.hasPermission(Permission.ORDERS_READ))
                        .flatMap(granted -> granted
                                ? Mono.just("orders")
                                : Mono.error(new ShopException(ErrorCode.FORBIDDEN, "Not allowed.")));
            }

            @GetMapping(ADMIN_PATH)
            Mono<String> admin() {
                return Mono.just("admin");
            }

            @GetMapping(PERMISSIONS_PATH)
            Mono<String> permissions() {
                return resolver.permissions()
                        .map(granted -> granted.isEmpty() ? "none" : sorted(granted.stream().toList()));
            }

            private static Map<String, Object> describe(CurrentUser user, String authorities) {
                Map<String, Object> body = new TreeMap<>();
                body.put("userId", user.userId());
                if (user.email() != null) {
                    body.put("email", user.email());
                }
                if (user.name() != null) {
                    body.put("name", user.name());
                }
                body.put("roles", sorted(user.roles().stream().toList()));
                body.put("permissions", sorted(user.permissions().stream().toList()));
                body.put("vendor", user.isVendor());
                body.put("authorities", authorities);
                return body;
            }

            private static String sorted(List<String> values) {
                return String.join(",", values.stream().sorted().toList());
            }
        }
    }
}
