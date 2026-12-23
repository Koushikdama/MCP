package com.shopmcp.user.client;

import com.shopmcp.user.client.dto.NotificationAcceptedDto;
import com.shopmcp.user.client.dto.NotificationRequestDto;
import com.shopmcp.user.config.ServiceUrls;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class NotificationClient {

    public static final String SERVICE_NAME = "notification-service";
    private static final String NOTIFICATIONS_PATH = "/internal/notifications";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;

    public NotificationClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                              DownstreamGuard downstreamGuard) {
        this.webClient = webClientFactory.create(serviceUrls.notificationService());
        this.downstreamGuard = downstreamGuard;
    }

    public Mono<NotificationAcceptedDto> send(NotificationRequestDto request) {
        return downstreamGuard.write(SERVICE_NAME, webClient.post()
                .uri(NOTIFICATIONS_PATH)
                .bodyValue(request)
                .retrieve()
                .bodyToMono(NotificationAcceptedDto.class));
    }
}
