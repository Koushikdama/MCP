package com.shopmcp.product.client;

import com.shopmcp.product.client.dto.GithubContentResponse;
import com.shopmcp.product.client.dto.GithubDeleteContentRequest;
import com.shopmcp.product.client.dto.GithubPutContentRequest;
import com.shopmcp.product.client.dto.StoreImageCommand;
import com.shopmcp.product.client.dto.StoredImage;
import com.shopmcp.product.config.GithubClientConfig;
import com.shopmcp.product.config.GithubStorageProperties;
import com.shopmcp.product.exception.ImageStorageException;
import java.util.Base64;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

@Component
public class GithubImageStorageClient implements ImageStorageClient {

    public static final String SERVICE = "github";
    private static final Logger log = LoggerFactory.getLogger(GithubImageStorageClient.class);
    private static final String RATE_LIMIT_RESET_HEADER = "x-ratelimit-reset";
    private static final String CONTENTS_PATH = "/repos/%s/%s/contents/%s";
    private static final String RAW_PATH = "%s/%s/%s/%s/%s";
    private static final int CONFLICT_RETRIES = 1;
    private static final double CONFLICT_JITTER = 0.5;

    private final WebClient webClient;
    private final GithubStorageProperties properties;
    private final DownstreamGuard guard;

    public GithubImageStorageClient(@Qualifier(GithubClientConfig.GITHUB_WEB_CLIENT) WebClient webClient,
                                    GithubStorageProperties properties, DownstreamGuard guard) {
        this.webClient = webClient;
        this.properties = properties;
        this.guard = guard;
        if (!properties.hasToken()) {
            log.warn("GitHub token is not configured; image upload and delete will fail");
        }
    }

    @Override
    public Mono<StoredImage> store(StoreImageCommand command) {
        if (!properties.hasToken()) {
            return Mono.error(new ImageStorageException());
        }
        GithubPutContentRequest body = new GithubPutContentRequest(command.commitMessage(),
                Base64.getEncoder().encodeToString(command.content()), properties.branch());
        Mono<GithubContentResponse> put = Mono.defer(() -> webClient.put()
                .uri(contentsPath(command.path()))
                .bodyValue(body)
                .retrieve()
                .bodyToMono(GithubContentResponse.class));
        return guard.write(SERVICE, put.retryWhen(conflictRetry()), properties.timeout())
                .map(response -> new StoredImage(response.content().path(), response.content().sha(),
                        rawUrl(command.path())))
                .onErrorMap(this::toStorageException);
    }

    @Override
    public Mono<Void> delete(String path, String sha, String commitMessage) {
        if (!properties.hasToken()) {
            return Mono.error(new ImageStorageException());
        }
        GithubDeleteContentRequest body = new GithubDeleteContentRequest(commitMessage, sha, properties.branch());
        Mono<Void> delete = Mono.defer(() -> webClient.method(HttpMethod.DELETE)
                        .uri(contentsPath(path))
                        .bodyValue(body)
                        .retrieve()
                        .toBodilessEntity()
                        .then())
                .onErrorResume(error -> DownstreamErrors.isStatus(error, HttpStatus.NOT_FOUND), error -> Mono.empty());
        return guard.write(SERVICE, delete.retryWhen(conflictRetry()), properties.timeout())
                .onErrorMap(this::toStorageException);
    }

    private Retry conflictRetry() {
        return Retry.backoff(CONFLICT_RETRIES, properties.conflictRetryBackoff())
                .jitter(CONFLICT_JITTER)
                .filter(this::isConflict)
                .onRetryExhaustedThrow((spec, signal) -> signal.failure());
    }

    private boolean isConflict(Throwable error) {
        return DownstreamErrors.isStatus(error, HttpStatus.CONFLICT)
                || DownstreamErrors.isStatus(error, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    private String contentsPath(String path) {
        return CONTENTS_PATH.formatted(properties.owner(), properties.repo(), path);
    }

    private String rawUrl(String path) {
        return RAW_PATH.formatted(properties.rawBaseUrl(), properties.owner(), properties.repo(), properties.branch(),
                path);
    }

    private Throwable toStorageException(Throwable error) {
        if (error instanceof ImageStorageException) {
            return error;
        }
        responseError(error).ifPresentOrElse(this::logResponseError,
                () -> log.atWarn().setMessage("GitHub image storage unavailable")
                        .addKeyValue("error", error.getClass().getSimpleName())
                        .log());
        return new ImageStorageException(error);
    }

    private void logResponseError(WebClientResponseException response) {
        int status = response.getStatusCode().value();
        if (status == HttpStatus.UNAUTHORIZED.value()) {
            log.atError().setMessage("GitHub token rejected").log();
        } else if (status == HttpStatus.FORBIDDEN.value() || status == HttpStatus.TOO_MANY_REQUESTS.value()) {
            log.atWarn().setMessage("GitHub rate limit or permission problem")
                    .addKeyValue("status", status)
                    .addKeyValue("rateLimitReset", response.getHeaders().getFirst(RATE_LIMIT_RESET_HEADER))
                    .log();
        } else if (status == HttpStatus.NOT_FOUND.value()) {
            log.atError().setMessage("GitHub repository, branch or path not found; check configuration").log();
        } else {
            log.atWarn().setMessage("GitHub request failed").addKeyValue("status", status).log();
        }
    }

    private static Optional<WebClientResponseException> responseError(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof WebClientResponseException response) {
                return Optional.of(response);
            }
            current = current.getCause();
        }
        return Optional.empty();
    }
}
