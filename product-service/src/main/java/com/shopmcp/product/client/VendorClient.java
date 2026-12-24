package com.shopmcp.product.client;

import com.shopmcp.product.client.dto.VendorBatchRequestDto;
import com.shopmcp.product.client.dto.VendorRatingDto;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import com.shopmcp.product.config.ServiceUrls;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import java.util.Collection;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
public class VendorClient {

    public static final String SERVICE = "vendor-service";
    private static final String BY_USER_PATH = "/internal/vendors/by-user/{userId}";
    private static final String BATCH_PATH = "/internal/vendors/batch";
    private static final String RATING_PATH = "/internal/vendors/{vendorId}/rating";

    private final WebClient webClient;
    private final DownstreamGuard guard;

    public VendorClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls, DownstreamGuard guard) {
        this.webClient = webClientFactory.create(serviceUrls.vendorService());
        this.guard = guard;
    }

    public Mono<VendorSummaryDto> findByUserId(String userId) {
        Mono<VendorSummaryDto> call = webClient.get()
                .uri(BY_USER_PATH, userId)
                .retrieve()
                .bodyToMono(VendorSummaryDto.class)
                .onErrorResume(error -> DownstreamErrors.isStatus(error, HttpStatus.NOT_FOUND), error -> Mono.empty())
                .onErrorMap(DownstreamErrors::isUnexpectedResponse,
                        error -> new DownstreamUnavailableException(SERVICE, error));
        return guard.read(SERVICE, call);
    }

    public Flux<VendorSummaryDto> findByIds(Collection<String> vendorIds) {
        if (vendorIds.isEmpty()) {
            return Flux.empty();
        }
        Flux<VendorSummaryDto> call = webClient.post()
                .uri(BATCH_PATH)
                .bodyValue(new VendorBatchRequestDto(vendorIds.stream().distinct().toList()))
                .retrieve()
                .bodyToFlux(VendorSummaryDto.class)
                .onErrorMap(DownstreamErrors::isUnexpectedResponse,
                        error -> new DownstreamUnavailableException(SERVICE, error));
        return guard.readMany(SERVICE, call);
    }

    public Mono<Void> updateRating(String vendorId, VendorRatingDto rating) {
        Mono<Void> call = webClient.put()
                .uri(RATING_PATH, vendorId)
                .bodyValue(rating)
                .retrieve()
                .toBodilessEntity()
                .then();
        return guard.idempotentWrite(SERVICE, call, DownstreamGuard.DEFAULT_TIMEOUT);
    }
}
