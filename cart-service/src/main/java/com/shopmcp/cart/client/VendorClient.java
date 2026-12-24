package com.shopmcp.cart.client;

import com.shopmcp.cart.client.dto.VendorSummaryDto;
import com.shopmcp.cart.config.CartProperties;
import com.shopmcp.cart.config.ServiceUrls;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import com.shopmcp.cart.exception.ShopException;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Component
public class VendorClient {

    public static final String SERVICE_NAME = "vendor-service";
    private static final String BY_USER_PATH = "/internal/vendors/by-user/{userId}";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;
    private final Duration timeout;

    public VendorClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                        DownstreamGuard downstreamGuard, CartProperties cartProperties) {
        this.webClient = webClientFactory.create(serviceUrls.vendorService());
        this.downstreamGuard = downstreamGuard;
        this.timeout = cartProperties.downstreamTimeout();
    }

    public Mono<VendorSummaryDto> findByUserId(String userId) {
        Mono<VendorSummaryDto> call = webClient.get()
                .uri(BY_USER_PATH, userId)
                .retrieve()
                .bodyToMono(VendorSummaryDto.class)
                .onErrorResume(WebClientResponseException.NotFound.class, error -> Mono.empty());
        return downstreamGuard.read(SERVICE_NAME, call, timeout)
                .onErrorMap(error -> !(error instanceof ShopException),
                        error -> new DownstreamUnavailableException(SERVICE_NAME, error));
    }
}
