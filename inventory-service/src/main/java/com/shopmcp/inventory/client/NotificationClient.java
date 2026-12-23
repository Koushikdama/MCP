package com.shopmcp.inventory.client;

import com.shopmcp.inventory.client.dto.NotificationRequestDto;
import com.shopmcp.inventory.config.ServiceUrls;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class NotificationClient {

    public static final String SERVICE_NAME = "notification-service";
    private static final String NOTIFICATIONS_PATH = "/internal/notifications";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;

    public NotificationClient(InternalWebClientFactory webClientFactory, DownstreamGuard downstreamGuard,
                              ServiceUrls serviceUrls) {
        this.webClient = webClientFactory.create(serviceUrls.notificationService());
        this.downstreamGuard = downstreamGuard;
    }

    public Mono<Void> send(NotificationRequestDto notification) {
        return downstreamGuard.write(SERVICE_NAME, webClient.post()
                .uri(NOTIFICATIONS_PATH)
                .bodyValue(notification)
                .retrieve()
                .toBodilessEntity()
                .then());
    }
}
