package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.ReservationDto;
import com.shopmcp.order.client.dto.ReservationRequest;
import com.shopmcp.order.client.dto.StockReturnRequest;
import com.shopmcp.order.client.dto.StockReturnResultDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.dto.response.StockCountsResponse;
import com.shopmcp.order.exception.ReservationNotActiveException;
import com.shopmcp.order.exception.StockReturnRejectedException;
import com.shopmcp.order.exception.StockUnavailableException;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

@Component
public class InventoryClient {

    static final String SERVICE = "inventory-service";
    private static final String RESERVATIONS_PATH = "/internal/inventory/reservations";
    private static final String COMMIT_PATH = "/internal/inventory/reservations/{reservationId}/commit";
    private static final String RELEASE_PATH = "/internal/inventory/reservations/{reservationId}/release";
    private static final String RETURNS_PATH = "/internal/inventory/returns";
    private static final int RESERVE_RETRIES = 1;
    private static final String VALIDATION_FAILED = "VALIDATION_FAILED";

    private static final String SUMMARY_PATH = "/internal/inventory/summary";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public InventoryClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                           ClientProperties properties) {
        this.webClient = factory.create(urls.inventoryService(), properties.defaultResponseTimeout());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<ReservationDto> reserve(ReservationRequest request) {
        Mono<ReservationDto> call = webClient.post().uri(RESERVATIONS_PATH)
                .bodyValue(request)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.CONFLICT),
                        response -> ClientResponses.problem(response)
                                .map(problem -> new StockUnavailableException(problem.unavailableItems())))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(ReservationDto.class)
                .timeout(timeout)
                .retryWhen(Retry.backoff(RESERVE_RETRIES, RetryPolicy.FIRST_BACKOFF)
                        .filter(RetryPolicy::isTransient)
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()));
        Duration overall = timeout.multipliedBy(RESERVE_RETRIES + 1L).plus(RetryPolicy.FIRST_BACKOFF.multipliedBy(2));
        return guard.write(SERVICE, call, overall);
    }

    public Mono<ReservationDto> commit(String reservationId) {
        Mono<ReservationDto> call = webClient.post().uri(COMMIT_PATH, reservationId)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.CONFLICT)
                                || ClientResponses.is(status, HttpStatus.NOT_FOUND),
                        response -> response.releaseBody()
                                .then(Mono.error(new ReservationNotActiveException(reservationId))))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(ReservationDto.class);
        return guard.idempotentWrite(SERVICE, call, timeout);
    }

    public Mono<Void> release(String reservationId) {
        Mono<Void> call = webClient.post().uri(RELEASE_PATH, reservationId)
                .exchangeToMono(response -> releaseOutcome(reservationId, response));
        return guard.idempotentWrite(SERVICE, call, timeout);
    }

    public Mono<StockReturnResultDto> returnStock(StockReturnRequest request) {
        Mono<StockReturnResultDto> call = webClient.post().uri(RETURNS_PATH)
                .bodyValue(request)
                .retrieve()
                .onStatus(InventoryClient::isRejectedReturn,
                        response -> ClientResponses.problem(response)
                                .map(problem -> new StockReturnRejectedException(request.orderId(),
                                        problem.code() == null ? VALIDATION_FAILED : problem.code(),
                                        HttpStatus.valueOf(response.statusCode().value()))))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(StockReturnResultDto.class);
        return guard.idempotentWrite(SERVICE, call, timeout);
    }
    public Mono<StockCountsResponse> counts(String vendorId) {
        Mono<StockCountsResponse> call = webClient.get().uri(uri -> uri.path(SUMMARY_PATH)
                        .queryParamIfPresent("vendorId", Optional.ofNullable(vendorId)).build())
                .retrieve()
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(StockCountsResponse.class);
        return guard.read(SERVICE, call, timeout);
    }

    private static Mono<Void> releaseOutcome(String reservationId, ClientResponse response) {
        HttpStatusCode status = response.statusCode();
        if (status.is2xxSuccessful() || ClientResponses.is(status, HttpStatus.NOT_FOUND)) {
            return response.releaseBody();
        }
        if (ClientResponses.is(status, HttpStatus.CONFLICT)) {
            return response.releaseBody().then(Mono.error(new ReservationNotActiveException(reservationId)));
        }
        if (ClientResponses.isInternalServerError(status)) {
            return ClientResponses.unavailable(SERVICE, response).flatMap(Mono::error);
        }
        return response.createError();
    }

    private static boolean isRejectedReturn(HttpStatusCode status) {
        return ClientResponses.is(status, HttpStatus.NOT_FOUND)
                || ClientResponses.is(status, HttpStatus.CONFLICT)
                || ClientResponses.is(status, HttpStatus.BAD_REQUEST);
    }
}
