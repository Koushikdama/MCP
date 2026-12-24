package com.shopmcp.inventory.client;

import com.shopmcp.inventory.config.ServiceUrls;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class ProductClient {

    public static final String SERVICE_NAME = "product-service";
    private static final String BACK_IN_STOCK_PATH = "/internal/products/{productId}/back-in-stock";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;

    public ProductClient(InternalWebClientFactory webClientFactory, DownstreamGuard downstreamGuard,
                         ServiceUrls serviceUrls) {
        this.webClient = webClientFactory.create(serviceUrls.productService());
        this.downstreamGuard = downstreamGuard;
    }

    public Mono<Void> announceBackInStock(String productId) {
        return downstreamGuard.idempotentWrite(SERVICE_NAME, webClient.post()
                .uri(BACK_IN_STOCK_PATH, productId)
                .retrieve()
                .toBodilessEntity()
                .then(), DownstreamGuard.DEFAULT_TIMEOUT);
    }
}
