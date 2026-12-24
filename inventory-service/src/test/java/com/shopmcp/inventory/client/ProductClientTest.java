package com.shopmcp.inventory.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.shopmcp.inventory.config.ServiceUrls;
import com.shopmcp.inventory.exception.DownstreamUnavailableException;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class ProductClientTest {

    private static final String PATH = "/internal/products/" + PRODUCT_A + "/back-in-stock";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static WireMockServer server;

    private ProductClient client;

    @BeforeAll
    static void start() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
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
                new DownstreamGuard(), new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl()));
    }

    @Test
    void announcesTheProduct() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(202)));

        StepVerifier.create(client.announceBackInStock(PRODUCT_A)).expectComplete().verify(TIMEOUT);

        server.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void outageIsReportedToTheCaller() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.announceBackInStock(PRODUCT_A))
                .expectError(DownstreamUnavailableException.class)
                .verify(TIMEOUT);
    }
}
