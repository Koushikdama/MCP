package com.shopmcp.notification.client;

import com.shopmcp.notification.client.dto.UserSummaryDto;
import com.shopmcp.notification.config.ServiceUrls;
import com.shopmcp.notification.exception.UserNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
public class UserClient {

    public static final String SERVICE_NAME = "user-service";
    static final String USER_PATH = "/internal/users/{userId}";
    static final String ADMINS_PATH = "/internal/users/admins";

    private final WebClient webClient;
    private final DownstreamGuard guard;

    public UserClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls, DownstreamGuard guard) {
        this.webClient = webClientFactory.create(serviceUrls.userService());
        this.guard = guard;
    }

    public Mono<UserSummaryDto> findById(String userId) {
        Mono<UserSummaryDto> call = webClient.get()
                .uri(USER_PATH, userId)
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(),
                        response -> Mono.error(new UserNotFoundException(userId)))
                .bodyToMono(UserSummaryDto.class);
        return guard.read(SERVICE_NAME, call);
    }

    public Flux<UserSummaryDto> findAdmins() {
        Flux<UserSummaryDto> call = webClient.get()
                .uri(ADMINS_PATH)
                .retrieve()
                .bodyToFlux(UserSummaryDto.class);
        return guard.readMany(SERVICE_NAME, call);
    }
}
