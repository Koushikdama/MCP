package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.ProductBatchRequest;
import com.shopmcp.order.client.dto.ProductSnapshotDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class ProductClient {

    static final String SERVICE = "product-service";
    private static final String BATCH_PATH = "/internal/products/batch";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public ProductClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                         ClientProperties properties) {
        this.webClient = factory.create(urls.productService());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<List<ProductSnapshotDto>> findByIds(Collection<String> productIds) {
        if (productIds.isEmpty()) {
            return Mono.just(List.of());
        }
        Mono<List<ProductSnapshotDto>> call = webClient.post().uri(BATCH_PATH)
                .bodyValue(new ProductBatchRequest(List.copyOf(productIds)))
                .retrieve()
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToFlux(ProductSnapshotDto.class)
                .collectList();
        return guard.read(SERVICE, call, timeout);
    }
}
