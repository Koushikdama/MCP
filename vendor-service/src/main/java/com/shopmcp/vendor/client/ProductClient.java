package com.shopmcp.vendor.client;

import com.shopmcp.vendor.client.dto.VendorVisibilityRequestDto;
import com.shopmcp.vendor.client.dto.VisibilityUpdateResultDto;
import com.shopmcp.vendor.config.DownstreamProperties;
import com.shopmcp.vendor.config.ServiceUrls;
import com.shopmcp.vendor.exception.DownstreamUnavailableException;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class ProductClient {

    public static final String SERVICE_NAME = "product-service";
    private static final String VISIBILITY_PATH = "/internal/products/by-vendor/{vendorId}/visibility";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;
    private final Duration timeout;

    public ProductClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                         DownstreamGuard downstreamGuard, DownstreamProperties downstreamProperties) {
        this.webClient = webClientFactory.create(serviceUrls.productService(),
                downstreamProperties.responseTimeout());
        this.downstreamGuard = downstreamGuard;
        this.timeout = downstreamProperties.timeout();
    }

    public Mono<VisibilityUpdateResultDto> setVendorVisibility(String vendorId, boolean vendorActive) {
        Mono<VisibilityUpdateResultDto> call = webClient.patch()
                .uri(VISIBILITY_PATH, vendorId)
                .bodyValue(new VendorVisibilityRequestDto(vendorActive))
                .retrieve()
                .bodyToMono(VisibilityUpdateResultDto.class);
        return downstreamGuard.idempotentWrite(SERVICE_NAME, call, timeout)
                .onErrorMap(DownstreamErrors::isServerError,
                        error -> new DownstreamUnavailableException(SERVICE_NAME, error));
    }
}
