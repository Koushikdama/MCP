package com.shopmcp.vendor;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.vendor.security.Permission;
import com.shopmcp.vendor.support.GatewayHeaders;
import com.shopmcp.vendor.util.Ids;
import java.util.Locale;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest
@AutoConfigureWebTestClient
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class VendorLifecycleEmulatorTest {

    private static final int PROJECT_SUFFIX_LENGTH = 8;
    private static final String ADMIN_ID = "44444444-4444-4444-8444-444444444444";
    private static final WireMockServer downstream = startDownstream();

    @Autowired
    private WebTestClient webTestClient;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.emulator-host", () -> System.getenv("FIRESTORE_EMULATOR_HOST"));
        registry.add("shopmcp.firebase.project-id", () -> "demo-vendor-it-"
                + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH).toLowerCase(Locale.ROOT));
        registry.add("shopmcp.services.user-service", downstream::baseUrl);
        registry.add("shopmcp.services.product-service", downstream::baseUrl);
        registry.add("shopmcp.services.notification-service", downstream::baseUrl);
    }

    @AfterAll
    static void stopDownstream() {
        downstream.stop();
    }

    @BeforeEach
    void stubDownstream() {
        downstream.resetAll();
        downstream.stubFor(post(urlPathMatching("/internal/users/.+/roles")).willReturn(json(200,
                "{\"id\":\"x\",\"roles\":[\"USER\",\"VENDOR\"]}")));
        downstream.stubFor(patch(urlPathMatching("/internal/products/by-vendor/.+/visibility"))
                .willReturn(json(200, "{\"updatedCount\":3}")));
        downstream.stubFor(post(urlEqualTo("/internal/notifications")).willReturn(json(202, "{\"accepted\":1}")));
    }

    @Test
    void fullLifecycleKeepsPublicViewLimitedToApprovedVendors() {
        String owner = Ids.newId();
        String storeName = "Lifecycle Store " + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH);
        String vendorId = apply(owner, storeName);

        webTestClient.get().uri("/api/vendors/{id}", vendorId)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
        webTestClient.get().uri("/api/vendors?search=" + storeName.split(" ")[2])
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
        webTestClient.get().uri("/api/vendors/{id}", vendorId)
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("PENDING")
                .jsonPath("$.gstin").isEqualTo("29AAKCK4521M1ZQ")
                .jsonPath("$.statusHistory.length()").isEqualTo(1);
        webTestClient.get().uri("/api/vendors?status=PENDING&search=" + storeName.split(" ")[2])
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(vendorId)
                .jsonPath("$.content[0].status").isEqualTo("PENDING");

        webTestClient.post().uri("/api/vendors/{id}/approve", vendorId)
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ, Permission.VENDORS_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("APPROVED")
                .jsonPath("$.approvedBy").isEqualTo(ADMIN_ID)
                .jsonPath("$.statusHistory.length()").isEqualTo(2)
                .jsonPath("$.statusHistory[1].fromStatus").isEqualTo("PENDING");
        downstream.verify(postRequestedFor(urlEqualTo("/internal/users/" + owner + "/roles"))
                .withRequestBody(equalToJson("{\"role\":\"VENDOR\",\"action\":\"GRANT\"}")));

        webTestClient.get().uri("/api/vendors/{id}", vendorId)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.storeName").isEqualTo(storeName)
                .jsonPath("$.city").isEqualTo("Mysuru")
                .jsonPath("$.businessEmail").doesNotExist()
                .jsonPath("$.businessPhone").doesNotExist()
                .jsonPath("$.gstin").doesNotExist()
                .jsonPath("$.memberSince").exists();
        webTestClient.get().uri("/api/vendors?search=" + storeName.split(" ")[2])
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(vendorId);

        webTestClient.post().uri("/api/vendors/{id}/suspend", vendorId)
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ, Permission.VENDORS_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"Counterfeit complaints\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("SUSPENDED");
        downstream.verify(patchRequestedFor(urlEqualTo("/internal/products/by-vendor/" + vendorId + "/visibility"))
                .withRequestBody(equalToJson("{\"vendorActive\":false}")));
        webTestClient.get().uri("/api/vendors/{id}", vendorId)
                .exchange()
                .expectStatus().isNotFound();
        webTestClient.put().uri("/api/vendors/me")
                .headers(GatewayHeaders.vendor(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateBody("Renamed While Suspended"))
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_ACTIVE");

        webTestClient.post().uri("/api/vendors/{id}/reactivate", vendorId)
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ, Permission.VENDORS_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("APPROVED")
                .jsonPath("$.suspensionReason").doesNotExist()
                .jsonPath("$.statusHistory.length()").isEqualTo(4);

        webTestClient.get().uri("/internal/vendors/by-user/{id}", owner)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(vendorId)
                .jsonPath("$.status").isEqualTo("APPROVED");
    }

    @Test
    void userCannotSeeOrEditAnotherUsersVendorProfile() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        apply(userA, "Private Store " + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH));

        webTestClient.get().uri("/api/vendors/me")
                .headers(GatewayHeaders.user(userB))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
        webTestClient.put().uri("/api/vendors/me")
                .headers(GatewayHeaders.vendor(userB))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateBody("Hijacked Store"))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
        webTestClient.get().uri("/api/vendors/me")
                .headers(GatewayHeaders.user(userA))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.userId").isEqualTo(userA);
    }

    @Test
    void duplicateApplicationsAndStoreNamesAreRejected() {
        String userA = Ids.newId();
        String suffix = Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH);
        apply(userA, "Café Unique " + suffix);

        webTestClient.post().uri("/api/vendors/apply")
                .headers(GatewayHeaders.user(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(applyBody("Another Name " + suffix))
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_APPLICATION_EXISTS");
        webTestClient.post().uri("/api/vendors/apply")
                .headers(GatewayHeaders.user(Ids.newId()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(applyBody("CAFE UNIQUE " + suffix.toUpperCase(Locale.ROOT)))
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("STORE_NAME_TAKEN");
    }

    @Test
    void rejectedApplicantCanReapplyOnSameRow() {
        String owner = Ids.newId();
        String vendorId = apply(owner, "Rejected Store " + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH));

        webTestClient.post().uri("/api/vendors/{id}/reject", vendorId)
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ, Permission.VENDORS_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"GSTIN does not match\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("REJECTED");
        webTestClient.get().uri("/api/vendors/me")
                .headers(GatewayHeaders.user(owner))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.rejectionReason").isEqualTo("GSTIN does not match");

        String reapplied = apply(owner, "Fixed Store " + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH));

        assertThat(reapplied).isEqualTo(vendorId);
        webTestClient.get().uri("/api/vendors/{id}", vendorId)
                .headers(GatewayHeaders.admin(ADMIN_ID, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("PENDING")
                .jsonPath("$.rejectionReason").doesNotExist()
                .jsonPath("$.statusHistory.length()").isEqualTo(3)
                .jsonPath("$.statusHistory[2].fromStatus").isEqualTo("REJECTED");
    }

    private String apply(String userId, String storeName) {
        return webTestClient.post().uri("/api/vendors/apply")
                .headers(GatewayHeaders.user(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(applyBody(storeName))
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().valueEquals(HttpHeaders.LOCATION, "/api/vendors/me")
                .expectBody(ApplyResult.class)
                .returnResult()
                .getResponseBody()
                .id();
    }

    private static String applyBody(String storeName) {
        return """
                {
                  "storeName": "%s",
                  "businessEmail": "owner@example.in",
                  "businessPhone": "+919845012345",
                  "gstin": "29AAKCK4521M1ZQ",
                  "pickupAddress": { "line1": "No. 18, Silk Weavers Colony", "city": "Mysuru",
                                     "state": "Karnataka", "postalCode": "570008" }
                }
                """.formatted(storeName);
    }

    private static String updateBody(String storeName) {
        return """
                {
                  "storeName": "%s",
                  "businessEmail": "owner@example.in",
                  "businessPhone": "+919845012345",
                  "pickupAddress": { "line1": "No. 18, Silk Weavers Colony", "city": "Mysuru",
                                     "state": "Karnataka", "postalCode": "570008" }
                }
                """.formatted(storeName);
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }

    private static WireMockServer startDownstream() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    private record ApplyResult(String id) {
    }
}
