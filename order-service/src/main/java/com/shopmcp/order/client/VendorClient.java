package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.VendorSearchDto;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.VendorCountsResponse;
import com.shopmcp.order.exception.VendorNotActiveException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class VendorClient {

    static final String SERVICE = "vendor-service";
    private static final String BY_USER_PATH = "/internal/vendors/by-user/{userId}";

    private static final String SUMMARY_PATH = "/internal/vendors/summary";
    private static final String BATCH_PATH = "/internal/vendors/batch";
    private static final String SEARCH_PATH = "/internal/vendors/search";
    private static final ParameterizedTypeReference<PageResponse<Map<String, Object>>> PAGE =
            new ParameterizedTypeReference<>() {
            };

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public VendorClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                        ClientProperties properties) {
        this.webClient = factory.create(urls.vendorService(), properties.defaultResponseTimeout());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<VendorSummaryDto> findByUserId(String userId) {
        Mono<VendorSummaryDto> call = webClient.get().uri(BY_USER_PATH, userId)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.NOT_FOUND),
                        response -> response.releaseBody().then(Mono.error(new VendorNotActiveException())))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(VendorSummaryDto.class)
                .switchIfEmpty(Mono.error(VendorNotActiveException::new));
        return guard.read(SERVICE, call, timeout);
    }

    public Mono<List<VendorSummaryDto>> findByIds(List<String> vendorIds) {
        if (vendorIds.isEmpty()) {
            return Mono.just(List.of());
        }
        Mono<List<VendorSummaryDto>> call = webClient.post().uri(BATCH_PATH)
                .bodyValue(Map.of("vendorIds", vendorIds))
                .retrieve()
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToFlux(VendorSummaryDto.class)
                .collectList();
        return guard.read(SERVICE, call, timeout);
    }

    public Mono<VendorCountsResponse> counts(Instant from, Instant to) {
        Mono<VendorCountsResponse> call = webClient.get().uri(uri -> uri.path(SUMMARY_PATH)
                        .queryParam("from", "{from}").queryParam("to", "{to}").build(from, to))
                .retrieve()
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(VendorCountsResponse.class);
        return guard.read(SERVICE, call, timeout);
    }

    public Mono<PageResponse<Map<String, Object>>> search(VendorSearchDto request) {
        Mono<PageResponse<Map<String, Object>>> call = webClient.post().uri(SEARCH_PATH)
                .bodyValue(request)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.BAD_REQUEST),
                        response -> ClientResponses.problem(response).map(ClientResponses::invalidFilter))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(PAGE);
        return guard.read(SERVICE, call, timeout);
    }
}
