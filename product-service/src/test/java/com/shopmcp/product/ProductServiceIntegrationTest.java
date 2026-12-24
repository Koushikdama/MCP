package com.shopmcp.product;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.USER_B;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static com.shopmcp.product.support.TestData.VENDOR_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.product.security.SystemRole;
import com.shopmcp.product.support.EmulatorSupport;
import com.shopmcp.product.support.GatewayRequests;
import com.shopmcp.product.support.TestData;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = EmulatorSupport.EMULATOR_HOST_VARIABLE, matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class ProductServiceIntegrationTest {

    private static final String PROJECT_ID = "demo-product-integration";
    private static final String STORE_MANAGE = "store:manage";
    private static final String CODE = "$.code";
    private static final String PRODUCT_PATH = "/api/products/{id}";
    private static final String STATUS_PATH = "/api/products/{id}/status";
    private static final String IMAGES_PATH = "/api/products/{id}/images";
    private static final String VENDOR_LISTING = "/api/products?vendorId={vendorId}&q=earbuds";
    private static final String REVIEWS_PATH = "/api/products/{id}/reviews";
    private static final String CUSTOMER = "44444444-4444-4444-8444-444444444444";
    private static final String VENDOR_RATING = "/internal/vendors/" + VENDOR_A + "/rating";
    private static final String NOTIFICATIONS = "/internal/notifications";
    private static final String DELIVERIES = "/internal/orders/deliveries";
    private static final String INACTIVE_BODY = "{\"status\":\"INACTIVE\"}";
    private static final WireMockServer downstream = startDownstream();

    @Autowired
    private WebTestClient webTestClient;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.project-id", () -> PROJECT_ID);
        registry.add("shopmcp.firebase.emulator-host", EmulatorSupport::emulatorHost);
        registry.add("shopmcp.services.vendor-service", downstream::baseUrl);
        registry.add("shopmcp.services.inventory-service", downstream::baseUrl);
        registry.add("shopmcp.services.order-service", downstream::baseUrl);
        registry.add("shopmcp.services.notification-service", downstream::baseUrl);
        registry.add("shopmcp.github.api-base-url", downstream::baseUrl);
        registry.add("shopmcp.github.token", () -> "integration-test-token");
    }

    @AfterAll
    static void stopDownstream() {
        downstream.stop();
    }

    @BeforeEach
    void reset() throws Exception {
        EmulatorSupport.clear(PROJECT_ID);
        downstream.resetAll();
        downstream.stubFor(get(urlEqualTo("/internal/vendors/by-user/" + USER_A))
                .willReturn(json(200, vendorJson(VENDOR_A, USER_A))));
        downstream.stubFor(get(urlEqualTo("/internal/vendors/by-user/" + USER_B))
                .willReturn(json(200, vendorJson(VENDOR_B, USER_B))));
        downstream.stubFor(post(urlEqualTo("/internal/vendors/batch"))
                .willReturn(json(200, "[" + vendorJson(VENDOR_A, USER_A) + "]")));
        downstream.stubFor(post(urlEqualTo("/internal/inventory")).willReturn(json(201, """
                {"productId":"p","vendorId":"%s","availableQuantity":50,"reservedQuantity":0,"lowStockThreshold":5}
                """.formatted(VENDOR_A))));
        downstream.stubFor(post(urlEqualTo("/internal/inventory/availability")).willReturn(json(200, "[]")));
        downstream.stubFor(put(urlPathMatching("/repos/.*/contents/products/.*")).willReturn(json(201, """
                {"content":{"name":"i.jpg","path":"products/i.jpg","sha":"sha-1","size":8},"commit":{"sha":"c"}}
                """)));
        downstream.stubFor(put(urlEqualTo(VENDOR_RATING)).willReturn(aResponse().withStatus(204)));
        downstream.stubFor(post(urlEqualTo(NOTIFICATIONS)).willReturn(aResponse().withStatus(202)));
        downstream.stubFor(get(urlPathEqualTo(DELIVERIES)).willReturn(json(200, "{\"delivered\":false}")));
        downstream.stubFor(get(urlPathEqualTo(DELIVERIES)).withQueryParam("userId", equalTo(CUSTOMER))
                .willReturn(json(200, "{\"delivered\":true,\"deliveredAt\":\"2026-12-20T10:00:00Z\"}")));
    }

    @Test
    void reviewLifecycleKeepsProductAndVendorRatingsRight() {
        String productId = createProduct(createCategoryTree());
        postReview(CUSTOMER, productId, 4).expectStatus().isCreated()
                .expectHeader().location("/api/products/" + productId + "/reviews/me")
                .expectBody().jsonPath("$.authorName").isEqualTo("Asha").jsonPath("$.status").isEqualTo("VISIBLE");
        postReview(CUSTOMER, productId, 5).expectStatus().isEqualTo(409)
                .expectBody().jsonPath(CODE).isEqualTo("REVIEW_ALREADY_EXISTS");
        postReview("55555555-5555-4555-8555-555555555555", productId, 1).expectStatus().isForbidden()
                .expectBody().jsonPath(CODE).isEqualTo("REVIEW_NOT_ALLOWED");
        postReview(CUSTOMER, productId, 6).expectStatus().isBadRequest();
        webTestClient.post().uri(REVIEWS_PATH, productId).headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"rating\":5}").exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(CODE).isEqualTo("REVIEW_NOT_ALLOWED");
        webTestClient.get().uri(REVIEWS_PATH + "/me", productId).exchange().expectStatus().isUnauthorized();

        webTestClient.get().uri(REVIEWS_PATH, productId).exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].rating").isEqualTo(4)
                .jsonPath("$.content[0].userId").doesNotExist()
                .jsonPath("$.content[0].status").doesNotExist();
        assertRating(productId, 4.0, 1);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            downstream.verify(putRequestedFor(urlEqualTo(VENDOR_RATING))
                    .withRequestBody(equalToJson("{\"average\":4.0,\"count\":1}")));
            downstream.verify(postRequestedFor(urlEqualTo(NOTIFICATIONS))
                    .withRequestBody(matchingJsonPath("$.type", equalTo("REVIEW_RECEIVED"))));
        });

        String reviewId = webTestClient.get().uri("/api/reviews").headers(storeManager(USER_A)).exchange()
                .expectStatus().isOk()
                .expectBody(JsonNode.class).returnResult().getResponseBody().at("/content/0/id").asString();
        webTestClient.get().uri("/api/reviews").headers(storeManager(USER_B)).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.totalElements").isEqualTo(0);
        moderate(reviewId, "{\"status\":\"HIDDEN\"}").expectStatus().isBadRequest();
        moderate(reviewId, "{\"status\":\"HIDDEN\",\"reason\":\"Abusive\"}").expectStatus().isOk();
        assertRating(productId, 0.0, 0);

        webTestClient.put().uri(REVIEWS_PATH + "/me", productId).headers(customer(CUSTOMER))
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"rating\":2}").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("HIDDEN").jsonPath("$.rating").isEqualTo(2);
        deleteReview(productId).expectStatus().isEqualTo(409)
                .expectBody().jsonPath(CODE).isEqualTo("REVIEW_HIDDEN");
        assertRating(productId, 0.0, 0);
        moderate(reviewId, "{\"status\":\"VISIBLE\"}").expectStatus().isOk();
        assertRating(productId, 2.0, 1);
        deleteReview(productId).expectStatus().isNoContent();
        deleteReview(productId).expectStatus().isNotFound();
        assertRating(productId, 0.0, 0);
    }

    @Test
    void wishlistHidesUnavailableProductsAndBackInStockNotifiesOnce() {
        String productId = createProduct(createCategoryTree());
        saveToWishlist(productId).expectStatus().isCreated()
                .expectBody().jsonPath("$.available").isEqualTo(true).jsonPath("$.inStock").isEqualTo(false);
        saveToWishlist(productId).expectStatus().isOk();
        saveToWishlist(TestData.PRODUCT_ID).expectStatus().isNotFound();

        announceBackInStock(productId);
        awaitBackInStock(productId);
        announceBackInStock(productId);
        webTestClient.get().uri("/api/wishlist").headers(customer(USER_B)).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.totalElements").isEqualTo(0);

        webTestClient.patch().uri(STATUS_PATH, productId).headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(INACTIVE_BODY).exchange()
                .expectStatus().isOk();
        webTestClient.get().uri("/api/wishlist").headers(customer(CUSTOMER)).exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].productName").isEqualTo("Acme Earbuds")
                .jsonPath("$.content[0].available").isEqualTo(false)
                .jsonPath("$.content[0].product").doesNotExist();
        for (int attempt = 0; attempt < 2; attempt++) {
            webTestClient.delete().uri("/api/wishlist/{id}", productId).headers(customer(CUSTOMER)).exchange()
                    .expectStatus().isNoContent();
        }
        awaitBackInStock(productId);
    }

    private WebTestClient.ResponseSpec postReview(String userId, String productId, int rating) {
        return webTestClient.post().uri(REVIEWS_PATH, productId).headers(customer(userId))
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"rating\":" + rating + "}").exchange();
    }

    private WebTestClient.ResponseSpec deleteReview(String productId) {
        return webTestClient.delete().uri(REVIEWS_PATH + "/me", productId).headers(customer(CUSTOMER)).exchange();
    }

    private WebTestClient.ResponseSpec moderate(String reviewId, String body) {
        return webTestClient.patch().uri("/api/reviews/{id}/status", reviewId)
                .headers(admin().andThen(gateway("reviews:moderate")))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    private void assertRating(String productId, double average, int count) {
        webTestClient.get().uri(PRODUCT_PATH, productId).exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.ratingAverage").isEqualTo(average)
                .jsonPath("$.ratingCount").isEqualTo(count);
    }

    private WebTestClient.ResponseSpec saveToWishlist(String productId) {
        return webTestClient.put().uri("/api/wishlist/{id}", productId).headers(customer(CUSTOMER)).exchange();
    }

    private void announceBackInStock(String productId) {
        webTestClient.post().uri("/internal/products/{id}/back-in-stock", productId).exchange()
                .expectStatus().isAccepted();
    }

    private static void awaitBackInStock(String productId) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> downstream.verify(1,
                postRequestedFor(urlEqualTo(NOTIFICATIONS))
                        .withRequestBody(matchingJsonPath("$.type", equalTo("BACK_IN_STOCK")))
                        .withRequestBody(matchingJsonPath("$.recipientId", equalTo(CUSTOMER)))
                        .withRequestBody(matchingJsonPath("$.referenceId", equalTo(productId)))));
    }

    private static Consumer<HttpHeaders> customer(String userId) {
        return GatewayRequests.user(userId, SystemRole.USER.name())
                .andThen(GatewayRequests.profile("asha@example.com", "Asha Rao"));
    }

    @Test
    void storeManagerCannotTouchAnotherStoresProduct() {
        String audio = createCategoryTree();
        String productId = createProduct(audio);
        String imageId = uploadImage(productId);

        webTestClient.put().uri("/api/products/{id}", productId)
                .headers(storeManager(USER_B))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateBody(audio, "Hijacked Earbuds"))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(storeManager(USER_B))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(INACTIVE_BODY)
                .exchange()
                .expectStatus().isNotFound();
        webTestClient.post().uri(IMAGES_PATH, productId)
                .headers(storeManager(USER_B))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(imagePart()))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
        webTestClient.delete().uri(IMAGES_PATH + "/{imageId}", productId, imageId)
                .headers(storeManager(USER_B))
                .exchange()
                .expectStatus().isNotFound();
        webTestClient.patch().uri(IMAGES_PATH + "/{imageId}/primary", productId, imageId)
                .headers(storeManager(USER_B))
                .exchange()
                .expectStatus().isNotFound();
        downstream.verify(0, deleteRequestedFor(urlPathMatching("/repos/.*")));
        downstream.verify(1, putRequestedFor(urlPathMatching("/repos/.*")));

        webTestClient.get().uri("/api/products/{id}", productId)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.name").isEqualTo("Acme Earbuds")
                .jsonPath("$.status").doesNotExist()
                .jsonPath("$.images[0].primary").isEqualTo(true)
                .jsonPath("$.vendor.storeName").isEqualTo("Acme Audio")
                .jsonPath("$.availability.availableQuantity").isEqualTo(0)
                .jsonPath("$.availability.inStock").isEqualTo(false);

        webTestClient.put().uri("/api/products/{id}", productId)
                .headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateBody(audio, "Acme Earbuds Gen 2"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.name").isEqualTo("Acme Earbuds Gen 2")
                .jsonPath("$.version").isEqualTo(1);
    }

    @Test
    void ownerListsOwnStoreInEveryStatusWhileOthersSeeOnlyThePublicCatalog() {
        String audio = createCategoryTree();
        String productId = createProduct(audio);
        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(INACTIVE_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("INACTIVE");

        webTestClient.get().uri(VENDOR_LISTING + "&status=INACTIVE&sort=updatedAt,desc", VENDOR_A)
                .headers(storeManager(USER_A))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(productId)
                .jsonPath("$.content[0].status").isEqualTo("INACTIVE")
                .jsonPath("$.content[0].sku").isEqualTo("ACME-EB-1");
        webTestClient.get().uri(VENDOR_LISTING, VENDOR_A)
                .headers(storeManager(USER_B))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
        webTestClient.get().uri(VENDOR_LISTING, VENDOR_A)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);

        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"ACTIVE\"}")
                .exchange()
                .expectStatus().isOk();
        webTestClient.get().uri(VENDOR_LISTING, VENDOR_A)
                .headers(storeManager(USER_B))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].status").doesNotExist();
    }

    @Test
    void ownerSeesOwnInactiveProductWhileOthersGetNotFound() {
        String audio = createCategoryTree();
        String productId = createProduct(audio);
        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(INACTIVE_BODY)
                .exchange()
                .expectStatus().isOk();

        webTestClient.get().uri(PRODUCT_PATH, productId)
                .headers(storeManager(USER_A))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE")
                .jsonPath("$.vendorId").isEqualTo(VENDOR_A);
        webTestClient.get().uri(PRODUCT_PATH, productId)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
        webTestClient.get().uri(PRODUCT_PATH, productId)
                .headers(storeManager(USER_B))
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void statusChangeFollowsModerationOrOwnershipRules() {
        String audio = createCategoryTree();
        String productId = createProduct(audio);

        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(storeManager(USER_B))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(INACTIVE_BODY)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(vendor(USER_B))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(INACTIVE_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(CODE).isEqualTo("FORBIDDEN");
        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(INACTIVE_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE")
                .jsonPath("$.version").isEqualTo(1);
        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(admin().andThen(gateway("products:moderate")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"ACTIVE\",\"reason\":\"Cleared\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("ACTIVE")
                .jsonPath("$.version").isEqualTo(2);
    }

    @Test
    void openApiDocsHideInternalEndpoints() {
        String docs = webTestClient.get().uri("/v3/api-docs")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(docs).contains("\"/api/products\"", "\"/api/products/{productId}/images\"")
                .doesNotContain("/internal/", "/vendor/");
    }

    @Test
    void publicSearchFindsCreatedProductAndHidesDeactivatedVendor() {
        String audio = createCategoryTree();
        String productId = createProduct(audio);

        webTestClient.get().uri("/api/products?q=earbuds&sort=price,asc")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(productId);

        webTestClient.patch().uri("/internal/products/by-vendor/{id}/visibility", VENDOR_A)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"vendorActive\":false}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.updatedCount").isEqualTo(1);

        webTestClient.get().uri("/api/products?q=earbuds")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
        webTestClient.get().uri("/api/products/{id}", productId)
                .exchange()
                .expectStatus().isNotFound();

        webTestClient.get().uri("/api/products?q=earbuds")
                .headers(gateway("products:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].vendorActive").isEqualTo(false)
                .jsonPath("$.content[0].status").isEqualTo("ACTIVE");
        webTestClient.get().uri("/api/products/{id}", productId)
                .headers(gateway("products:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.vendorActive").isEqualTo(false);
    }

    @Test
    void moderatorDeactivatesProductAndOnlyPrivilegedCallersStillSeeIt() {
        String audio = createCategoryTree();
        String productId = createProduct(audio);

        webTestClient.patch().uri(STATUS_PATH, productId)
                .headers(admin().andThen(gateway("products:moderate")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\",\"reason\":\"Counterfeit\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE")
                .jsonPath("$.version").isEqualTo(1);

        webTestClient.get().uri("/api/products/{id}", productId)
                .exchange()
                .expectStatus().isNotFound();
        webTestClient.get().uri("/api/products?status=INACTIVE")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
        webTestClient.get().uri("/api/products?status=INACTIVE")
                .headers(gateway("products:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(productId);
        webTestClient.get().uri("/api/products/{id}", productId)
                .headers(gateway("products:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE");
    }

    private String createCategoryTree() {
        String electronics = postCategory("{\"name\":\"Electronics\"}");
        return postCategory("{\"name\":\"Audio\",\"parentId\":\"" + electronics + "\"}");
    }

    private String postCategory(String body) {
        return webTestClient.post().uri("/api/categories")
                .headers(admin().andThen(gateway("categories:manage")))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody()
                .get("id")
                .toString();
    }

    private String createProduct(String categoryId) {
        String productId = webTestClient.post().uri("/api/products")
                .headers(storeManager(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"sku":"acme-eb-1","name":"Acme Earbuds","brand":"Acme","price":1299.00,"mrp":1999.00,
                         "categoryId":"%s","initialStock":50}
                        """.formatted(categoryId))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody()
                .get("id")
                .toString();
        downstream.verify(postRequestedFor(urlEqualTo("/internal/inventory")));
        return productId;
    }

    private String uploadImage(String productId) {
        return webTestClient.post().uri(IMAGES_PATH, productId)
                .headers(storeManager(USER_A))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(imagePart()))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody()
                .get("id")
                .toString();
    }

    private static MultiValueMap<String, HttpEntity<?>> imagePart() {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(TestData.jpegBytes()) {
            @Override
            public String getFilename() {
                return "front.jpg";
            }
        }).contentType(MediaType.IMAGE_JPEG);
        return builder.build();
    }

    private static String updateBody(String categoryId, String name) {
        return """
                {"name":"%s","brand":"Acme","price":1199.00,"mrp":1999.00,"categoryId":"%s",
                 "attributes":[{"name":"Color","value":"Black"}]}
                """.formatted(name, categoryId);
    }

    private static Consumer<HttpHeaders> vendor(String userId) {
        return GatewayRequests.user(userId, SystemRole.VENDOR.name());
    }

    private static Consumer<HttpHeaders> admin() {
        return GatewayRequests.user("admin-user", SystemRole.ADMIN.name());
    }

    private static Consumer<HttpHeaders> storeManager(String userId) {
        return vendor(userId).andThen(gateway(STORE_MANAGE));
    }

    private static Consumer<HttpHeaders> gateway(String permissions) {
        return GatewayRequests.permissions(permissions);
    }

    private static String vendorJson(String vendorId, String userId) {
        return "{\"id\":\"%s\",\"userId\":\"%s\",\"storeName\":\"Acme Audio\",\"status\":\"APPROVED\"}"
                .formatted(vendorId, userId);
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
}
