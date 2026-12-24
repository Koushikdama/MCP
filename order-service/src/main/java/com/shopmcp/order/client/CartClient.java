package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.CartDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class CartClient {

    static final String SERVICE = "cart-service";
    private static final String CART_PATH = "/internal/carts/{userId}";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public CartClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                      ClientProperties properties) {
        this.webClient = factory.create(urls.cartService(), properties.defaultResponseTimeout());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<CartDto> getCart(String userId) {
        Mono<CartDto> call = webClient.get().uri(CART_PATH, userId)
                .retrieve()
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(CartDto.class)
                .defaultIfEmpty(new CartDto(userId, null));
        return guard.read(SERVICE, call, timeout);
    }

    public Mono<Void> clearCart(String userId) {
        Mono<Void> call = webClient.delete().uri(CART_PATH, userId)
                .retrieve()
                .toBodilessEntity()
                .then();
        return guard.write(SERVICE, call, timeout);
    }
}
