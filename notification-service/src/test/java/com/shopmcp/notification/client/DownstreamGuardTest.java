package com.shopmcp.notification.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.notification.exception.DownstreamTimeoutException;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import com.shopmcp.notification.exception.ShopException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DownstreamGuardTest {

    private static final String SERVICE = "product-service";

    private final DownstreamGuard guard = new DownstreamGuard();

    @Test
    void serverErrorBecomesUnavailable() {
        Mono<String> call = Mono.error(WebClientResponseException.create(500, "boom", null, null, null));

        StepVerifier.create(guard.write(SERVICE, call))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(DownstreamUnavailableException.class))
                .verify();
    }

    @Test
    void timeoutBecomesDownstreamTimeout() {
        StepVerifier.create(guard.write(SERVICE, Mono.<String>never(), Duration.ofMillis(50)))
                .expectError(DownstreamTimeoutException.class)
                .verify();
    }

    @Test
    void domainErrorsPassThrough() {
        ShopException notFound = new ShopException("PRODUCT_NOT_FOUND", HttpStatus.NOT_FOUND, "Not found", "missing");

        StepVerifier.create(guard.read(SERVICE, Mono.<String>error(notFound)))
                .expectErrorSatisfies(error -> assertThat(error).isSameAs(notFound))
                .verify();
    }

    @Test
    void clientErrorsAreNotTranslated() {
        WebClientResponseException badRequest = WebClientResponseException.create(400, "bad", null, null, null);

        assertThat(DownstreamGuard.translate(SERVICE, badRequest)).isSameAs(badRequest);
        assertThat(DownstreamGuard.translate(SERVICE, new TimeoutException()))
                .isInstanceOf(DownstreamTimeoutException.class);
    }
}
