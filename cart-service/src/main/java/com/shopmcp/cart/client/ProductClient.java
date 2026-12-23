package com.shopmcp.cart.client;

import com.shopmcp.cart.client.dto.ProductBatchRequest;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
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
public class ProductClient {

    public static final String SERVICE_NAME = "product-service";
    static final String BATCH_PATH = "/internal/products/batch";
    static final int BATCH_LIMIT = 100;

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;
    private final Duration timeout;

    public ProductClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                         DownstreamGuard downstreamGuard, CartProperties cartProperties) {
        this.webClient = webClientFactory.create(serviceUrls.productService());
        this.downstreamGuard = downstreamGuard;
        this.timeout = cartProperties.downstreamTimeout();
    }

    public Flux<ProductSnapshotDto> findByIds(Collection<String> productIds) {
        return Flux.fromIterable(productIds)
                .distinct()
                .buffer(BATCH_LIMIT)
                .concatMap(this::fetchBatch);
    }

    private Flux<ProductSnapshotDto> fetchBatch(List<String> productIds) {
        Flux<ProductSnapshotDto> call = webClient.post()
                .uri(BATCH_PATH)
                .bodyValue(new ProductBatchRequest(productIds))
                .retrieve()
                .bodyToFlux(ProductSnapshotDto.class);
        return downstreamGuard.readMany(SERVICE_NAME, call, timeout)
                .onErrorMap(error -> !(error instanceof ShopException),
                        error -> new DownstreamUnavailableException(SERVICE_NAME, error));
    }
}
