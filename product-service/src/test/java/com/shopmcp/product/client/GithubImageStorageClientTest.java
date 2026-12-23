package com.shopmcp.product.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.product.client.dto.StoreImageCommand;
import com.shopmcp.product.config.GithubClientConfig;
import com.shopmcp.product.config.GithubStorageProperties;
import com.shopmcp.product.exception.ImageStorageException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class GithubImageStorageClientTest {

    private static final String TOKEN = "ghp_test_token_value";
    private static final String PATH = "products/v-1/p-1/i-1.jpg";
    private static final String CONTENTS_URL = "/repos/shopmcp-dev/shopmcp-images/contents/" + PATH;
    private static final byte[] CONTENT = "image-bytes".getBytes(StandardCharsets.UTF_8);
    private static final String CREATED_JSON = """
            {"content":{"name":"i-1.jpg","path":"%s","sha":"abc123","size":11,"download_url":"https://x"},
             "commit":{"sha":"c0ffee"}}
            """.formatted(PATH);
    private static final String CONFLICT_SCENARIO = "conflict";
    private static final String RETRIED = "retried";
    private static WireMockServer server;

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
    void reset() {
        server.resetAll();
    }

    @Test
    void storesImageWithBase64ContentAndAuthHeaders() {
        server.stubFor(put(urlEqualTo(CONTENTS_URL)).willReturn(json(201, CREATED_JSON)));

        StepVerifier.create(client(TOKEN).store(command()))
                .assertNext(stored -> {
                    assertThat(stored.path()).isEqualTo(PATH);
                    assertThat(stored.sha()).isEqualTo("abc123");
                    assertThat(stored.url()).isEqualTo(
                            "https://raw.githubusercontent.com/shopmcp-dev/shopmcp-images/main/" + PATH);
                })
                .verifyComplete();
        server.verify(putRequestedFor(urlEqualTo(CONTENTS_URL))
                .withHeader(HttpHeaders.AUTHORIZATION, equalTo("Bearer " + TOKEN))
                .withHeader(HttpHeaders.ACCEPT, equalTo("application/vnd.github+json"))
                .withHeader("X-GitHub-Api-Version", equalTo("2022-11-28"))
                .withRequestBody(equalToJson("""
                        {"message":"add image","content":"%s","branch":"main"}
                        """.formatted(Base64.getEncoder().encodeToString(CONTENT)))));
    }

    @Test
    void conflictIsRetriedOnce() {
        server.stubFor(put(urlEqualTo(CONTENTS_URL)).inScenario(CONFLICT_SCENARIO).whenScenarioStateIs(STARTED)
                .willReturn(json(409, "{\"message\":\"conflict\"}")).willSetStateTo(RETRIED));
        server.stubFor(put(urlEqualTo(CONTENTS_URL)).inScenario(CONFLICT_SCENARIO).whenScenarioStateIs(RETRIED)
                .willReturn(json(201, CREATED_JSON)));

        StepVerifier.create(client(TOKEN).store(command()))
                .assertNext(stored -> assertThat(stored.sha()).isEqualTo("abc123"))
                .verifyComplete();
        server.verify(2, putRequestedFor(urlEqualTo(CONTENTS_URL)));
    }

    @Test
    void repeatedConflictFails() {
        server.stubFor(put(urlEqualTo(CONTENTS_URL)).willReturn(json(422, "{\"message\":\"sha\"}")));

        StepVerifier.create(client(TOKEN).store(command()))
                .expectError(ImageStorageException.class)
                .verify();
        server.verify(2, putRequestedFor(urlEqualTo(CONTENTS_URL)));
    }

    @Test
    void rejectedTokenBecomesStorageFailureWithoutLeakingToken() {
        server.stubFor(put(urlEqualTo(CONTENTS_URL)).willReturn(json(401, "{\"message\":\"Bad credentials\"}")));

        StepVerifier.create(client(TOKEN).store(command()))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(ImageStorageException.class);
                    assertThat(error.getMessage()).doesNotContain(TOKEN);
                })
                .verify();
        server.verify(1, putRequestedFor(urlEqualTo(CONTENTS_URL)));
    }

    @Test
    void missingTokenFailsWithoutCallingGithub() {
        StepVerifier.create(client("").store(command()))
                .expectError(ImageStorageException.class)
                .verify();
        server.verify(0, putRequestedFor(urlEqualTo(CONTENTS_URL)));
    }

    @Test
    void deletesFileWithSha() {
        server.stubFor(delete(urlEqualTo(CONTENTS_URL)).willReturn(json(200, "{\"commit\":{\"sha\":\"d\"}}")));

        StepVerifier.create(client(TOKEN).delete(PATH, "abc123", "remove image")).verifyComplete();
        server.verify(deleteRequestedFor(urlEqualTo(CONTENTS_URL)).withRequestBody(equalToJson(
                "{\"message\":\"remove image\",\"sha\":\"abc123\",\"branch\":\"main\"}")));
    }

    @Test
    void deletingMissingFileSucceeds() {
        server.stubFor(delete(urlEqualTo(CONTENTS_URL)).willReturn(json(404, "{\"message\":\"Not Found\"}")));

        StepVerifier.create(client(TOKEN).delete(PATH, "abc123", "remove image")).verifyComplete();
    }

    @Test
    void deleteServerErrorFails() {
        server.stubFor(delete(urlEqualTo(CONTENTS_URL)).willReturn(aResponse().withStatus(500)));

        StepVerifier.create(client(TOKEN).delete(PATH, "abc123", "remove image"))
                .expectError(ImageStorageException.class)
                .verify();
    }

    private static GithubImageStorageClient client(String token) {
        GithubStorageProperties properties = new GithubStorageProperties(server.baseUrl(),
                "https://raw.githubusercontent.com", token, "shopmcp-dev", "shopmcp-images", "main", "products",
                Duration.ofSeconds(5), Duration.ofMillis(10));
        WebClient webClient = GithubClientConfig.create(WebClient.builder(), properties);
        return new GithubImageStorageClient(webClient, properties, new DownstreamGuard());
    }

    private static StoreImageCommand command() {
        return new StoreImageCommand(PATH, CONTENT, "add image");
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }
}
