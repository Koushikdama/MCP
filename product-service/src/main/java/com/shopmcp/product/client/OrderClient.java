package com.shopmcp.product.client;

import com.shopmcp.product.client.dto.DeliveryDto;
import com.shopmcp.product.config.DownstreamProperties;
import com.shopmcp.product.config.ServiceUrls;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class OrderClient {

    public static final String SERVICE = "order-service";
    private static final String DELIVERIES_PATH = "/internal/orders/deliveries?userId={userId}&productId={productId}";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public OrderClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls, DownstreamGuard guard,
                       DownstreamProperties properties) {
        this.webClient = webClientFactory.create(serviceUrls.orderService(), properties.defaultResponseTimeout());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<DeliveryDto> findDelivery(String userId, String productId) {
        Mono<DeliveryDto> call = webClient.get()
                .uri(DELIVERIES_PATH, userId, productId)
                .retrieve()
                .bodyToMono(DeliveryDto.class)
                .onErrorMap(DownstreamErrors::isUnexpectedResponse,
                        error -> new DownstreamUnavailableException(SERVICE, error));
        return guard.read(SERVICE, call, timeout);
    }
}
