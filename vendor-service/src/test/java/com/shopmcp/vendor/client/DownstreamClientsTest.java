package com.shopmcp.vendor.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.vendor.client.dto.NotificationChannel;
import com.shopmcp.vendor.client.dto.NotificationRequestDto;
import com.shopmcp.vendor.client.dto.NotificationType;
import com.shopmcp.vendor.client.dto.RecipientType;
import com.shopmcp.vendor.config.DownstreamProperties;
import com.shopmcp.vendor.config.ServiceUrls;
import com.shopmcp.vendor.exception.ShopException;
import com.shopmcp.vendor.security.CurrentUser;
import com.shopmcp.vendor.security.GatewayAuthentication;
import com.shopmcp.vendor.security.InternalHeaders;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class DownstreamClientsTest {

    private static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CALL_TIMEOUT = Duration.ofMillis(300);
    private static final int SLOW_RESPONSE_MILLIS = 1_000;
    private static final String USER_ID = "11111111-1111-4111-8111-111111111111";
    private static final String VENDOR_ID = "33333333-3333-4333-8333-333333333333";
    private static final String ROLES_URL = "/internal/users/" + USER_ID + "/roles";
    private static final String VISIBILITY_URL = "/internal/products/by-vendor/" + VENDOR_ID + "/visibility";
    private static final String NOTIFICATIONS_URL = "/internal/notifications";
    private static final WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());

    private UserClient userClient;
    private ProductClient productClient;
    private NotificationClient notificationClient;

    @BeforeAll
    static void startServer() {
        server.start();
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    @BeforeEach
    void setUp() {
        server.resetAll();
        InternalWebClientFactory factory = new InternalWebClientFactory(WebClient.builder());
        ServiceUrls urls = new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl());
        DownstreamProperties properties = new DownstreamProperties(CALL_TIMEOUT);
        DownstreamGuard guard = new DownstreamGuard();
        userClient = new UserClient(factory, urls, guard, properties);
        productClient = new ProductClient(factory, urls, guard, properties);
        notificationClient = new NotificationClient(factory, urls, guard, properties);
    }

    @Test
    void grantVendorRoleSendsGrant() {
        server.stubFor(post(urlEqualTo(ROLES_URL)).willReturn(json(200,
                "{\"id\":\"" + USER_ID + "\",\"email\":\"asha@example.com\",\"firstName\":\"Asha\","
                        + "\"lastName\":\"Rao\",\"status\":\"ACTIVE\",\"roles\":[\"USER\",\"VENDOR\"],"
                        + "\"extra\":true}")));

        StepVerifier.create(userClient.grantVendorRole(USER_ID))
                .assertNext(user -> assertThat(user.roles()).containsExactly("USER", "VENDOR"))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        server.verify(postRequestedFor(urlEqualTo(ROLES_URL))
                .withRequestBody(equalToJson("{\"role\":\"VENDOR\",\"action\":\"GRANT\"}")));
    }

    @Test
    void forwardsCallerIdFromGatewayIdentity() {
        server.stubFor(patch(urlEqualTo(VISIBILITY_URL)).willReturn(json(200, "{\"updatedCount\":1}")));
        CurrentUser caller = new CurrentUser(USER_ID, null, null, Set.of("ADMIN"), Set.of());

        StepVerifier.create(productClient.setVendorVisibility(VENDOR_ID, true)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                                new GatewayAuthentication(caller))))
                .expectNextCount(1)
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        server.verify(patchRequestedFor(urlEqualTo(VISIBILITY_URL))
                .withHeader(InternalHeaders.USER_ID, equalTo(USER_ID)));
    }

    @Test
    void grantVendorRoleMapsNotFoundToUserNotFoundWithoutRetry() {
        server.stubFor(post(urlEqualTo(ROLES_URL)).willReturn(json(404, "{\"code\":\"USER_NOT_FOUND\"}")));

        StepVerifier.create(userClient.grantVendorRole(USER_ID))
                .expectErrorSatisfies(error -> assertCode(error, "USER_NOT_FOUND"))
                .verify(VERIFY_TIMEOUT);
        server.verify(1, postRequestedFor(urlEqualTo(ROLES_URL)));
    }

    @Test
    void grantVendorRoleRetriesServiceUnavailableThenFails() {
        server.stubFor(post(urlEqualTo(ROLES_URL)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(userClient.grantVendorRole(USER_ID))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_UNAVAILABLE"))
                .verify(VERIFY_TIMEOUT);
        server.verify(3, postRequestedFor(urlEqualTo(ROLES_URL)));
    }

    @Test
    void grantVendorRoleMapsInternalErrorToUnavailable() {
        server.stubFor(post(urlEqualTo(ROLES_URL)).willReturn(aResponse().withStatus(500)));

        StepVerifier.create(userClient.grantVendorRole(USER_ID))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_UNAVAILABLE"))
                .verify(VERIFY_TIMEOUT);
    }

    @Test
    void grantVendorRoleTimesOut() {
        server.stubFor(post(urlEqualTo(ROLES_URL)).willReturn(json(200, "{}")
                .withFixedDelay(SLOW_RESPONSE_MILLIS)));

        StepVerifier.create(userClient.grantVendorRole(USER_ID))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_TIMEOUT"))
                .verify(VERIFY_TIMEOUT);
    }

    @Test
    void setVendorVisibilitySendsFlag() {
        server.stubFor(patch(urlEqualTo(VISIBILITY_URL)).willReturn(json(200, "{\"updatedCount\":12}")));

        StepVerifier.create(productClient.setVendorVisibility(VENDOR_ID, false))
                .assertNext(result -> assertThat(result.updatedCount()).isEqualTo(12))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        server.verify(patchRequestedFor(urlEqualTo(VISIBILITY_URL))
                .withRequestBody(equalToJson("{\"vendorActive\":false}")));
    }

    @Test
    void setVendorVisibilityFailureMapsToUnavailable() {
        server.stubFor(patch(urlEqualTo(VISIBILITY_URL)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(productClient.setVendorVisibility(VENDOR_ID, true))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_UNAVAILABLE"))
                .verify(VERIFY_TIMEOUT);
        server.verify(3, patchRequestedFor(urlEqualTo(VISIBILITY_URL)));
    }

    @Test
    void notificationIsPostedOnce() {
        server.stubFor(post(urlEqualTo(NOTIFICATIONS_URL)).willReturn(json(202, "{\"accepted\":1}")));
        NotificationRequestDto request = new NotificationRequestDto(RecipientType.ADMINS, null,
                NotificationType.VENDOR_APPLICATION_RECEIVED, "New vendor application", "Kaveri applied",
                List.of(NotificationChannel.IN_APP), "VENDOR", VENDOR_ID);

        StepVerifier.create(notificationClient.send(request))
                .expectComplete()
                .verify(VERIFY_TIMEOUT);

        server.verify(postRequestedFor(urlEqualTo(NOTIFICATIONS_URL))
                .withRequestBody(equalToJson("{\"recipientType\":\"ADMINS\",\"type\":\"VENDOR_APPLICATION_RECEIVED\","
                        + "\"title\":\"New vendor application\",\"message\":\"Kaveri applied\","
                        + "\"channels\":[\"IN_APP\"],\"referenceType\":\"VENDOR\",\"referenceId\":\""
                        + VENDOR_ID + "\"}", true, true)));
    }

    @Test
    void notificationFailureIsNotRetried() {
        server.stubFor(post(urlEqualTo(NOTIFICATIONS_URL)).willReturn(aResponse().withStatus(503)));
        NotificationRequestDto request = new NotificationRequestDto(RecipientType.USER, USER_ID,
                NotificationType.VENDOR_APPROVED, "Approved", "Live", List.of(NotificationChannel.EMAIL),
                "VENDOR", VENDOR_ID);

        StepVerifier.create(notificationClient.send(request))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_UNAVAILABLE"))
                .verify(VERIFY_TIMEOUT);
        server.verify(1, postRequestedFor(urlEqualTo(NOTIFICATIONS_URL)));
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }

    private static void assertCode(Throwable error, String code) {
        assertThat(error).isInstanceOf(ShopException.class);
        assertThat(((ShopException) error).getCode()).isEqualTo(code);
    }
}
