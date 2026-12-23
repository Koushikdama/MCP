package com.shopmcp.order.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.support.TestData;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

abstract class WireMockClientTest {

    static final Duration TIMEOUT = Duration.ofMillis(400);
    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());

    InternalWebClientFactory factory;
    ServiceUrls urls;
    DownstreamGuard guard;
    ClientProperties properties;

    @BeforeAll
    static void start() {
        SERVER.start();
    }

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void resetServer() {
        SERVER.resetAll();
        factory = new InternalWebClientFactory(WebClient.builder());
        urls = TestData.serviceUrls(SERVER.baseUrl());
        guard = new DownstreamGuard();
        properties = new ClientProperties(TIMEOUT, TIMEOUT, Duration.ofSeconds(60), 100);
    }

    static ResponseDefinitionBuilder json(String body) {
        return json(200, body);
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }

    static ResponseDefinitionBuilder problem(int status, String code) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .withBody("{\"status\":" + status + ",\"code\":\"" + code + "\",\"detail\":\"" + code + " detail\"}");
    }

    static ResponseDefinitionBuilder status(int status) {
        return aResponse().withStatus(status);
    }
}
