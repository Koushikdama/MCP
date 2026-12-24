package com.shopmcp.inventory.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.shopmcp.inventory.client.dto.NotificationRequestDto;
import com.shopmcp.inventory.config.ServiceUrls;
import com.shopmcp.inventory.exception.DownstreamUnavailableException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class NotificationClientTest {

    private static final String PATH = "/internal/notifications";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final NotificationRequestDto NOTIFICATION = new NotificationRequestDto("VENDOR", VENDOR_ID,
            "LOW_STOCK", "Low stock alert", "Only 3 unit(s) left.", List.of("IN_APP", "EMAIL"), "PRODUCT",
            PRODUCT_A);
    private static WireMockServer server;

    private NotificationClient client;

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
        client = new NotificationClient(new InternalWebClientFactory(WebClient.builder()),
                new DownstreamGuard(), new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl()));
    }

    @Test
    void postsTheNotificationContract() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(202)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"accepted\":1}")));

        StepVerifier.create(client.send(NOTIFICATION)).expectComplete().verify(TIMEOUT);

        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(equalToJson("{\"recipientType\":\"VENDOR\",\"recipientId\":\"" + VENDOR_ID
                        + "\",\"type\":\"LOW_STOCK\",\"title\":\"Low stock alert\","
                        + "\"message\":\"Only 3 unit(s) left.\",\"channels\":[\"IN_APP\",\"EMAIL\"],"
                        + "\"referenceType\":\"PRODUCT\",\"referenceId\":\"" + PRODUCT_A + "\"}")));
    }

    @Test
    void failedNotificationIsNotRetried() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.send(NOTIFICATION))
                .expectError(DownstreamUnavailableException.class)
                .verify(TIMEOUT);

        server.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }
}
