package com.shopmcp.inventory.client;

import com.shopmcp.inventory.client.dto.VendorSummaryDto;
import com.shopmcp.inventory.config.ServiceUrls;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class VendorClient {

    public static final String SERVICE_NAME = "vendor-service";
    private static final String BY_USER_PATH = "/internal/vendors/by-user/{userId}";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;

    public VendorClient(InternalWebClientFactory webClientFactory, DownstreamGuard downstreamGuard,
                        ServiceUrls serviceUrls) {
        this.webClient = webClientFactory.create(serviceUrls.vendorService());
        this.downstreamGuard = downstreamGuard;
    }

    public Mono<VendorSummaryDto> findByUserId(String userId) {
        return downstreamGuard.read(SERVICE_NAME, webClient.get()
                .uri(BY_USER_PATH, userId)
                .exchangeToMono(this::toVendor));
    }

    private Mono<VendorSummaryDto> toVendor(ClientResponse response) {
        if (response.statusCode().value() == HttpStatus.NOT_FOUND.value()) {
            return response.releaseBody().then(Mono.empty());
        }
        if (response.statusCode().is2xxSuccessful()) {
            return response.bodyToMono(VendorSummaryDto.class);
        }
        return response.createError();
    }
}
