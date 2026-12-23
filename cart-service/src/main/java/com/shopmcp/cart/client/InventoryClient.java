package com.shopmcp.cart.client;

import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.AvailabilityRequest;
import com.shopmcp.cart.config.CartProperties;
import com.shopmcp.cart.config.ServiceUrls;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import com.shopmcp.cart.exception.ShopException;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

@Component
public class InventoryClient {

    public static final String SERVICE_NAME = "inventory-service";
    static final String AVAILABILITY_PATH = "/internal/inventory/availability";
    static final int BATCH_LIMIT = 100;

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;
    private final Duration timeout;

    public InventoryClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                           DownstreamGuard downstreamGuard, CartProperties cartProperties) {
        this.webClient = webClientFactory.create(serviceUrls.inventoryService());
        this.downstreamGuard = downstreamGuard;
        this.timeout = cartProperties.downstreamTimeout();
    }

    public Flux<AvailabilityDto> availability(Collection<String> productIds) {
        return Flux.fromIterable(productIds)
                .distinct()
                .buffer(BATCH_LIMIT)
                .concatMap(this::fetchBatch);
    }

    private Flux<AvailabilityDto> fetchBatch(List<String> productIds) {
        Flux<AvailabilityDto> call = webClient.post()
                .uri(AVAILABILITY_PATH)
                .bodyValue(new AvailabilityRequest(productIds))
                .retrieve()
                .bodyToFlux(AvailabilityDto.class);
        return downstreamGuard.readMany(SERVICE_NAME, call, timeout)
                .onErrorMap(error -> !(error instanceof ShopException),
                        error -> new DownstreamUnavailableException(SERVICE_NAME, error));
    }
}
