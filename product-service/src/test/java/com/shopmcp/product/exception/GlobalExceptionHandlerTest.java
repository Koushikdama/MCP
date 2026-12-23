package com.shopmcp.product.exception;

import com.shopmcp.product.config.WebSupportConfig;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.security.autoconfigure.ReactiveUserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@SpringBootTest(classes = GlobalExceptionHandlerTest.TestApplication.class)
@AutoConfigureWebTestClient
class GlobalExceptionHandlerTest {

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void shopExceptionBecomesProblemDetailWithCode() {
        webTestClient.get().uri("/api/samples/conflict")
                .header("X-Correlation-Id", "corr-12345678")
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().valueEquals("X-Correlation-Id", "corr-12345678")
                .expectBody()
                .jsonPath("$.code").isEqualTo("SAMPLE_CONFLICT")
                .jsonPath("$.type").isEqualTo("https://shopmcp.dev/errors/sample-conflict")
                .jsonPath("$.title").isEqualTo("Sample conflict")
                .jsonPath("$.detail").isEqualTo("The sample is in conflict.")
                .jsonPath("$.instance").isEqualTo("/api/samples/conflict")
                .jsonPath("$.correlationId").isEqualTo("corr-12345678")
                .jsonPath("$.timestamp").exists();
    }

    @Test
    void validationFailureListsFieldErrors() {
        webTestClient.post().uri("/api/samples")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"\",\"quantity\":0}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors.length()").isEqualTo(2);
    }

    @Test
    void methodValidationKeepsBodyFieldNames() {
        webTestClient.post().uri("/api/samples/abc/lines")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"\",\"quantity\":0}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[?(@.field == 'name')]").exists()
                .jsonPath("$.errors[?(@.field == 'quantity')]").exists()
                .jsonPath("$.errors[?(@.field == 'request')]").doesNotExist();
    }

    @Test
    void methodValidationReportsPathVariableName() {
        webTestClient.post().uri("/api/samples/NOT-VALID/lines")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"ok\",\"quantity\":1}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.errors[0].field").isEqualTo("sampleId");
    }

    @Test
    void malformedJsonIsMalformedRequest() {
        webTestClient.post().uri("/api/samples")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{not json")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void missingIdempotencyKeyHasDedicatedCode() {
        webTestClient.post().uri("/api/samples/idempotent")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_MISSING");
    }

    @Test
    void unexpectedErrorHidesDetails() {
        webTestClient.get().uri("/api/samples/boom")
                .exchange()
                .expectStatus().is5xxServerError()
                .expectBody()
                .jsonPath("$.code").isEqualTo("INTERNAL_ERROR")
                .jsonPath("$.detail").isEqualTo("An unexpected error occurred.");
    }

    @Test
    void unknownRouteIsResourceNotFound() {
        webTestClient.get().uri("/api/does-not-exist")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.code").isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void generatedCorrelationIdIsReturned() {
        webTestClient.get().uri("/api/samples/unauthorized")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().exists("X-Correlation-Id")
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = ReactiveUserDetailsServiceAutoConfiguration.class)
    @Import({WebSupportConfig.class, TestApplication.SampleController.class})
    static class TestApplication {

        @Bean
        SecurityWebFilterChain testSecurity(ServerHttpSecurity http) {
            return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                    .authorizeExchange(exchange -> exchange.anyExchange().permitAll())
                    .build();
        }

        record SampleRequest(@NotBlank String name, @Min(1) int quantity) {
        }

        @RestController
        static class SampleController {

            @GetMapping("/api/samples/conflict")
            Mono<String> conflict() {
                return Mono.error(new ShopException("SAMPLE_CONFLICT", HttpStatus.CONFLICT,
                        "Sample conflict", "The sample is in conflict."));
            }

            @GetMapping("/api/samples/boom")
            Mono<String> boom() {
                return Mono.error(new IllegalStateException("secret internal detail"));
            }

            @GetMapping("/api/samples/unauthorized")
            Mono<String> unauthorized() {
                return Mono.error(new ShopException(ErrorCode.UNAUTHORIZED, "Authentication is required."));
            }

            @PostMapping("/api/samples")
            Mono<SampleRequest> create(@Valid @RequestBody SampleRequest request) {
                return Mono.just(request);
            }

            @PostMapping("/api/samples/{sampleId}/lines")
            Mono<SampleRequest> createLine(@PathVariable @Pattern(regexp = "^[a-z]{3}$") String sampleId,
                                           @Valid @RequestBody SampleRequest request) {
                return Mono.just(request);
            }

            @PostMapping("/api/samples/idempotent")
            Mono<String> idempotent(@RequestHeader("Idempotency-Key") String key) {
                return Mono.just(key);
            }
        }
    }
}
