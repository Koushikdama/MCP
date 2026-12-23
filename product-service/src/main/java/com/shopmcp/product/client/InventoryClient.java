package com.shopmcp.product.client;

import com.shopmcp.product.client.dto.AvailabilityDto;
import com.shopmcp.product.client.dto.AvailabilityRequestDto;
import com.shopmcp.product.client.dto.CreateInventoryRequestDto;
import com.shopmcp.product.client.dto.InventoryDto;
import com.shopmcp.product.config.ServiceUrls;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import java.util.Collection;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
public class InventoryClient {

    public static final String SERVICE = "inventory-service";
    private static final String INVENTORY_PATH = "/internal/inventory";
    private static final String AVAILABILITY_PATH = "/internal/inventory/availability";

    private final WebClient webClient;
    private final DownstreamGuard guard;

    public InventoryClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                           DownstreamGuard guard) {
        this.webClient = webClientFactory.create(serviceUrls.inventoryService());
        this.guard = guard;
    }

    public Mono<InventoryDto> createInventory(CreateInventoryRequestDto request) {
        Mono<InventoryDto> call = webClient.post()
                .uri(INVENTORY_PATH)
                .bodyValue(request)
                .retrieve()
                .bodyToMono(InventoryDto.class)
                .onErrorResume(error -> DownstreamErrors.isStatus(error, HttpStatus.CONFLICT),
                        error -> Mono.just(InventoryDto.created(request)))
                .onErrorMap(DownstreamErrors::isUnexpectedResponse,
                        error -> new DownstreamUnavailableException(SERVICE, error));
        return guard.idempotentWrite(SERVICE, call, DownstreamGuard.DEFAULT_TIMEOUT);
    }

    public Flux<AvailabilityDto> findAvailability(Collection<String> productIds) {
        if (productIds.isEmpty()) {
            return Flux.empty();
        }
        Flux<AvailabilityDto> call = webClient.post()
                .uri(AVAILABILITY_PATH)
                .bodyValue(new AvailabilityRequestDto(productIds.stream().distinct().toList()))
                .retrieve()
                .bodyToFlux(AvailabilityDto.class)
                .onErrorMap(DownstreamErrors::isUnexpectedResponse,
                        error -> new DownstreamUnavailableException(SERVICE, error));
        return guard.readMany(SERVICE, call);
    }
}
