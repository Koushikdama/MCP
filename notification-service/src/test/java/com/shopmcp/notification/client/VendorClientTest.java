package com.shopmcp.notification.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.shopmcp.notification.config.ServiceUrls;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class VendorClientTest {

    private static final String VENDOR_ID = "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7";
    private static final String OWNER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String BATCH_PATH = "/internal/vendors/batch";
    private static WireMockServer server;

    private VendorClient client;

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
        client = new VendorClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl()), new DownstreamGuard());
    }

    @Test
    void postsVendorIdsAndReadsSummaries() {
        server.stubFor(post(urlEqualTo(BATCH_PATH)).willReturn(aResponse().withStatus(200)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("[{\"id\":\"" + VENDOR_ID + "\",\"userId\":\"" + OWNER_ID
                        + "\",\"storeName\":\"Acme Audio\",\"status\":\"APPROVED\"}]")));

        StepVerifier.create(client.findByIds(List.of(VENDOR_ID)))
                .assertNext(vendor -> {
                    assertThat(vendor.id()).isEqualTo(VENDOR_ID);
                    assertThat(vendor.userId()).isEqualTo(OWNER_ID);
                    assertThat(vendor.storeName()).isEqualTo("Acme Audio");
                })
                .verifyComplete();

        server.verify(postRequestedFor(urlEqualTo(BATCH_PATH))
                .withRequestBody(equalToJson("{\"vendorIds\":[\"" + VENDOR_ID + "\"]}")));
    }

    @Test
    void unknownVendorIsOmitted() {
        server.stubFor(post(urlEqualTo(BATCH_PATH)).willReturn(aResponse().withStatus(200)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("[]")));

        StepVerifier.create(client.findByIds(List.of(VENDOR_ID))).verifyComplete();
    }

    @Test
    void unavailableVendorServiceIsRetriedThenMapped() {
        server.stubFor(post(urlEqualTo(BATCH_PATH)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findByIds(List.of(VENDOR_ID)))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        server.verify(3, postRequestedFor(urlEqualTo(BATCH_PATH)));
    }

    @Test
    void emptyIdListMakesNoCall() {
        StepVerifier.create(client.findByIds(List.of())).verifyComplete();

        server.verify(0, postRequestedFor(urlEqualTo(BATCH_PATH)));
    }
}
