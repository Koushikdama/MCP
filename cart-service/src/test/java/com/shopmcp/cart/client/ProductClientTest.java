package com.shopmcp.cart.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.cart.config.CartProperties;
import com.shopmcp.cart.config.ServiceUrls;
import com.shopmcp.cart.exception.DownstreamTimeoutException;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import com.shopmcp.cart.security.CurrentUser;
import com.shopmcp.cart.security.GatewayAuthentication;
import com.shopmcp.cart.security.GatewayHeaders;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class ProductClientTest {

    private static final String PRODUCT_ID = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";
    private static final String PATH = "/internal/products/batch";
    private static final Duration TIMEOUT = Duration.ofMillis(300);
    private static final int RETRIED_CALLS = 3;
    private static final WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());

    private ProductClient client;

    @BeforeAll
    static void start() {
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void setUp() {
        server.resetAll();
        client = new ProductClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl()), new DownstreamGuard(),
                new CartProperties(50, 10, TIMEOUT));
    }

    @Test
    void readsSnapshots() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(json("""
                [{"id":"%s","vendorId":"v1","sku":"SE-BOAT-AD141","name":"boAt Airdopes 141","price":1299.00,
                  "currency":"INR","status":"ACTIVE","purchasable":true,"primaryImageUrl":"https://img/1",
                  "extraField":"ignored"}]
                """.formatted(PRODUCT_ID))));

        StepVerifier.create(client.findByIds(List.of(PRODUCT_ID)).collectList())
                .assertNext(products -> {
                    assertThat(products).hasSize(1);
                    assertThat(products.getFirst().price()).isEqualByComparingTo(new BigDecimal("1299.00"));
                    assertThat(products.getFirst().purchasable()).isTrue();
                    assertThat(products.getFirst().sku()).isEqualTo("SE-BOAT-AD141");
                })
                .verifyComplete();

        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(equalToJson("{\"productIds\":[\"" + PRODUCT_ID + "\"]}")));
    }

    @Test
    void forwardsTheGatewayUserIdToTheProductService() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(json("[]")));
        CurrentUser user = new CurrentUser("user-1", null, null, Set.of("USER"), Set.of());

        StepVerifier.create(client.findByIds(List.of(PRODUCT_ID)).collectList()
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new GatewayAuthentication(user))))
                .assertNext(products -> assertThat(products).isEmpty())
                .verifyComplete();

        server.verify(postRequestedFor(urlEqualTo(PATH)).withHeader(GatewayHeaders.USER_ID, equalTo("user-1")));
    }

    @Test
    void splitsLargeRequestsIntoBatchesOfOneHundred() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(json("[]")));
        List<String> ids = IntStream.range(0, 150).mapToObj(index -> "id-" + index).toList();

        StepVerifier.create(client.findByIds(ids)).verifyComplete();

        server.verify(2, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void emptyRequestMakesNoCall() {
        StepVerifier.create(client.findByIds(List.of())).verifyComplete();

        server.verify(0, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void serviceUnavailableIsRetriedThenMapped() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findByIds(List.of(PRODUCT_ID)))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        server.verify(RETRIED_CALLS, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void serverErrorIsMappedWithoutRetry() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(500)));

        StepVerifier.create(client.findByIds(List.of(PRODUCT_ID)))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        server.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void slowResponseIsATimeout() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(json("[]").withFixedDelay(1_000)));

        StepVerifier.create(client.findByIds(List.of(PRODUCT_ID)))
                .expectError(DownstreamTimeoutException.class)
                .verify(Duration.ofSeconds(10));
    }

    private static ResponseDefinitionBuilder json(String body) {
        return aResponse().withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).withBody(body);
    }
}
