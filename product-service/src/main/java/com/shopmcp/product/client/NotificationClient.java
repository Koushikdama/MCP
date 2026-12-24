package com.shopmcp.product.client;

import com.shopmcp.product.client.dto.NotificationRequestDto;
import com.shopmcp.product.config.DownstreamProperties;
import com.shopmcp.product.config.ServiceUrls;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class NotificationClient {

    public static final String SERVICE = "notification-service";
    private static final String NOTIFICATIONS_PATH = "/internal/notifications";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public NotificationClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                              DownstreamGuard guard, DownstreamProperties properties) {
        this.webClient = webClientFactory.create(serviceUrls.notificationService(),
                properties.defaultResponseTimeout());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<Void> send(NotificationRequestDto request) {
        Mono<Void> call = webClient.post()
                .uri(NOTIFICATIONS_PATH)
                .bodyValue(request)
                .retrieve()
                .toBodilessEntity()
                .then();
        return guard.write(SERVICE, call, timeout);
    }
}
