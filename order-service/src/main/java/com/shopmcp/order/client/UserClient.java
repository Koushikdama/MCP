package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.AddressDto;
import com.shopmcp.order.client.dto.UserSearchDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.UserCountsResponse;
import com.shopmcp.order.exception.AddressNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class UserClient {

    static final String SERVICE = "user-service";
    private static final String ADDRESS_PATH = "/internal/users/{userId}/addresses/{addressId}";

    private static final String SUMMARY_PATH = "/internal/users/summary";
    private static final String SEARCH_PATH = "/internal/users/search";
    private static final ParameterizedTypeReference<PageResponse<Map<String, Object>>> PAGE =
            new ParameterizedTypeReference<>() {
            };

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public UserClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                      ClientProperties properties) {
        this.webClient = factory.create(urls.userService(), properties.defaultResponseTimeout());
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

    public Mono<UserCountsResponse> counts(Instant from, Instant to) {
        Mono<UserCountsResponse> call = webClient.get().uri(uri -> uri.path(SUMMARY_PATH)
                        .queryParam("from", "{from}").queryParam("to", "{to}").build(from, to))
                .retrieve()
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(UserCountsResponse.class);
        return guard.read(SERVICE, call, timeout);
    }

    public Mono<PageResponse<Map<String, Object>>> search(UserSearchDto request) {
        Mono<PageResponse<Map<String, Object>>> call = webClient.post().uri(SEARCH_PATH)
                .bodyValue(request)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.BAD_REQUEST),
                        response -> ClientResponses.problem(response).map(ClientResponses::invalidFilter))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(PAGE);
        return guard.read(SERVICE, call, timeout);
    }
}
