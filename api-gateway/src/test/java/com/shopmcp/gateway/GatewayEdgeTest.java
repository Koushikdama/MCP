package com.shopmcp.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.notMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Mono;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"shopmcp.gateway.rate-limits.auth-per-minute=3",
                "shopmcp.gateway.rate-limits.user-per-minute=1000"})
@AutoConfigureWebTestClient
class GatewayEdgeTest {

    private static final String USER_TOKEN = "user-token";
    private static final String STAFF_TOKEN = "staff-token";
    private static final String ADMIN_TOKEN = "admin-token";
    private static final String UNREACHABLE = "http://127.0.0.1:1";
    private static final WireMockServer backend = startBackend();

    @Autowired
    private WebTestClient webTestClient;
    @Autowired
    private RouteLocator routeLocator;

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.gateway.services.user-service", backend::baseUrl);
        registry.add("shopmcp.gateway.services.cart-service", backend::baseUrl);
        registry.add("shopmcp.gateway.services.product-service", backend::baseUrl);
        registry.add("shopmcp.gateway.services.order-service", backend::baseUrl);
        registry.add("shopmcp.gateway.services.vendor-service", () -> UNREACHABLE);
        registry.add("shopmcp.gateway.firebase-auth.identity-toolkit-url", backend::baseUrl);
        registry.add("shopmcp.gateway.firebase-auth.secure-token-url", backend::baseUrl);
    }

    @AfterAll
    static void stopBackend() {
        backend.stop();
    }

    @BeforeEach
    void resetBackend() {
        backend.resetAll();
        backend.stubFor(get(urlPathMatching("/internal/auth/users/[^/]+/session-status")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("{\"tokensValidAfter\":0,\"disabled\":false}")));
    }

    @Test
    void routesWithMultiStepWritesAllowFifteenSeconds() {
        List<String> writeRoutes = List.of("users", "vendors", "products", "inventory", "cart");

        assertThat(routeLocator.getRoutes()
                .filter(route -> writeRoutes.contains(route.getId()))
                .collectList()
                .block())
                .hasSize(writeRoutes.size())
                .allSatisfy(route -> assertThat(route.getMetadata())
                        .containsEntry(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR, 15_000L));
    }

    @Test
    void internalPathsAreHiddenEvenWithoutToken() {
        webTestClient.get().uri("/internal/inventory/reservations")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code").isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void protectedRouteWithoutTokenIsUnauthorized() {
        webTestClient.get().uri("/api/cart")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void invalidTokenIsUnauthorized() {
        webTestClient.get().uri("/api/cart")
                .header(HttpHeaders.AUTHORIZATION, "Bearer garbage")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void forwardsAuthenticatedRequestsWithGatewayHeadersOnly() {
        backend.stubFor(get(urlEqualTo("/api/cart")).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"items\":[]}")));

        webTestClient.get().uri("/api/cart")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .header("X-User-Id", "someone-else")
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Permissions", "orders:manage")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Correlation-Id")
                .expectBody().jsonPath("$.items").isArray();

        backend.verify(getRequestedFor(urlEqualTo("/api/cart"))
                .withHeader("X-Internal-Token", absent())
                .withHeader("X-User-Id", equalTo("user-1"))
                .withHeader("X-User-Email", equalTo("user-1%40example.com"))
                .withHeader("X-User-Name", equalTo("Jos%C3%A9+user-1"))
                .withHeader("X-User-Roles", equalTo("USER"))
                .withHeader("X-User-Permissions", matching("(.*,)?cart:manage:own(,.*)?"))
                .withHeader("X-User-Permissions", notMatching(".*orders:manage.*"))
                .withHeader("X-Correlation-Id", matching(".+"))
                .withHeader(HttpHeaders.AUTHORIZATION, matching("Bearer " + USER_TOKEN)));
    }

    @Test
    void swaggerUiListsEveryServiceWithoutToken() {
        webTestClient.get().uri("/v3/api-docs/swagger-config")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.urls.length()").isEqualTo(9)
                .jsonPath("$.urls[0].name").isEqualTo("api-gateway")
                .jsonPath("$.urls[?(@.name == 'cart-service')].url").isEqualTo("/docs/cart-service/v3/api-docs");
    }

    @Test
    void serviceApiDocsArePublicAndKeepTheGatewayHost() {
        backend.stubFor(get(urlEqualTo("/v3/api-docs")).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"openapi\":\"3.1.0\"}")));

        webTestClient.get().uri("/docs/cart-service/v3/api-docs")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.openapi").isEqualTo("3.1.0");

        backend.verify(getRequestedFor(urlEqualTo("/v3/api-docs"))
                .withHeader(HttpHeaders.HOST, notMatching(".*:" + backend.port())));
    }

    @Test
    void productSearchIsPublicAndDashboardsAreNot() {
        backend.stubFor(post(urlEqualTo("/api/products/search")).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"content\":[]}")));

        webTestClient.post().uri("/api/products/search")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange()
                .expectStatus().isOk();
        for (String path : List.of("/api/dashboard/store", "/api/dashboard/platform")) {
            webTestClient.get().uri(path).exchange().expectStatus().isUnauthorized();
            webTestClient.get().uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                    .exchange()
                    .expectStatus().isForbidden();
        }
        webTestClient.post().uri("/api/dashboard/search")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"type\":\"USERS\"}")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void plainUserCannotListUsers() {
        webTestClient.get().uri("/api/users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void customRolePermissionOpensTheSameEndpointAndIsForwarded() {
        backend.stubFor(get(urlEqualTo("/api/users")).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"content\":[]}")));

        webTestClient.get().uri("/api/users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN)
                .exchange()
                .expectStatus().isOk();

        backend.verify(getRequestedFor(urlEqualTo("/api/users"))
                .withHeader("X-User-Permissions", matching("(.*,)?users:read(,.*)?")));
    }

    @Test
    void customRoleCannotUseAPermissionItWasNotGranted() {
        webTestClient.patch().uri("/api/users/user-9/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void systemOnlyPermissionsInTokenClaimsAreIgnored() {
        webTestClient.get().uri("/api/roles")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + STAFF_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void adminRoleGetsItsPermissionsFromTheGatewayConfig() {
        backend.stubFor(get(urlEqualTo("/api/roles")).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("[]")));

        webTestClient.get().uri("/api/roles")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ADMIN_TOKEN)
                .exchange()
                .expectStatus().isOk();

        backend.verify(getRequestedFor(urlEqualTo("/api/roles"))
                .withHeader("X-User-Permissions", matching("(.*,)?roles:manage(,.*)?"))
                .withHeader("X-User-Permissions", matching("(.*,)?orders:manage(,.*)?")));
    }

    @Test
    void pathWithoutRuleIsDenied() {
        webTestClient.get().uri("/api/unmapped")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ADMIN_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
        webTestClient.get().uri("/api/unmapped")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void adminPathsNoLongerExist() {
        webTestClient.get().uri("/api/admin/users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ADMIN_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void customerFeaturesNeedATokenAndStaffFeaturesAPermission() {
        for (String path : List.of("/api/wishlist", "/api/returns", "/api/support/queries",
                "/api/products/p-1/reviews/me")) {
            webTestClient.get().uri(path).exchange().expectStatus().isUnauthorized();
        }
        for (String path : List.of("/api/coupons", "/api/coupons/SAVE10", "/api/payouts", "/api/payouts/balance",
                "/api/payouts/balances", "/api/reviews")) {
            webTestClient.get().uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                    .exchange()
                    .expectStatus().isForbidden();
        }
        for (String path : List.of("/api/coupons", "/api/payouts", "/api/returns/r-1/accept",
                "/api/returns/r-1/reject", "/api/support/queries/q-1/close")) {
            webTestClient.post().uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                    .exchange()
                    .expectStatus().isForbidden();
        }
        webTestClient.post().uri("/api/products/p-1/reviews").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void publicReviewsNeedNoToken() {
        backend.stubFor(get(urlEqualTo("/api/products/p-1/reviews")).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"content\":[]}")));

        webTestClient.get().uri("/api/products/p-1/reviews").exchange().expectStatus().isOk();
    }

    @Test
    void customerCannotCreateProducts() {
        webTestClient.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void customerCannotChangeStock() {
        webTestClient.post().uri("/api/inventory/p-1/restock")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void customerCannotShipFulfilments() {
        webTestClient.post().uri("/api/fulfilments/f-1/ship")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void oldVendorPathsNoLongerExist() {
        webTestClient.get().uri("/api/vendor/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ADMIN_TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void unavailableServiceReturnsFallbackProblem() {
        webTestClient.get().uri("/api/vendors")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().valueEquals(HttpHeaders.RETRY_AFTER, "30")
                .expectBody()
                .jsonPath("$.code").isEqualTo("DOWNSTREAM_UNAVAILABLE");
    }

    @Test
    void authRoutesAreRateLimitedPerIp() {
        for (int attempt = 0; attempt < 3; attempt++) {
            tokenRequest()
                    .expectStatus().isBadRequest()
                    .expectBody().jsonPath("$.error").isEqualTo("invalid_grant");
        }
        tokenRequest()
                .expectStatus().isEqualTo(429)
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectBody()
                .jsonPath("$.code").isEqualTo("RATE_LIMITED");
    }

    private WebTestClient.ResponseSpec tokenRequest() {
        return webTestClient.post().uri("/oauth2/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type", "authorization_code")
                        .with("client_id", "shopmcp-web")
                        .with("code", "unknown-code")
                        .with("redirect_uri", "http://localhost:5173/oauth2/callback")
                        .with("code_verifier", "v".repeat(43)))
                .exchange();
    }

    private static WireMockServer startBackend() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    @TestConfiguration
    static class StubJwtDecoder {

        @Bean
        @Primary
        ReactiveJwtDecoder reactiveJwtDecoder() {
            Map<String, Jwt> tokens = Map.of(
                    USER_TOKEN, jwt(USER_TOKEN, "user-1", List.of("USER"), List.of()),
                    STAFF_TOKEN, jwt(STAFF_TOKEN, "staff-1", List.of("USER", "SUPPORT_AGENT"),
                            List.of("users:read", "roles:manage", "store:manage")),
                    ADMIN_TOKEN, jwt(ADMIN_TOKEN, "admin-1", List.of("USER", "ADMIN"), List.of()));
            return token -> tokens.containsKey(token)
                    ? Mono.just(tokens.get(token))
                    : Mono.error(new BadJwtException("Invalid token"));
        }

        private static Jwt jwt(String value, String subject, List<String> roles, List<String> permissions) {
            return Jwt.withTokenValue(value)
                    .header("alg", "RS256")
                    .subject(subject)
                    .claim("email", subject + "@example.com")
                    .claim("name", "José " + subject)
                    .claim("roles", roles)
                    .claim("permissions", permissions)
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
        }
    }
}
