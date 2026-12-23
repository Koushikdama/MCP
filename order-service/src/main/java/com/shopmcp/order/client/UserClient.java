package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.AddressDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.exception.AddressNotFoundException;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class UserClient {

    static final String SERVICE = "user-service";
    private static final String ADDRESS_PATH = "/internal/users/{userId}/addresses/{addressId}";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public UserClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                      ClientProperties properties) {
        this.webClient = factory.create(urls.userService());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<AddressDto> getAddress(String userId, String addressId) {
        Mono<AddressDto> call = webClient.get().uri(ADDRESS_PATH, userId, addressId)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.NOT_FOUND),
                        response -> response.releaseBody().then(Mono.error(new AddressNotFoundException(addressId))))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(AddressDto.class)
                .switchIfEmpty(Mono.error(() -> new AddressNotFoundException(addressId)));
        return guard.read(SERVICE, call, timeout);
    }
}
