package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.NotificationRequestDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class NotificationClient {

    static final String SERVICE = "notification-service";
    private static final String NOTIFICATIONS_PATH = "/internal/notifications";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public NotificationClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                              ClientProperties properties) {
        this.webClient = factory.create(urls.notificationService(), properties.defaultResponseTimeout());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<Void> send(NotificationRequestDto request) {
        Mono<Void> call = webClient.post().uri(NOTIFICATIONS_PATH)
                .bodyValue(request)
                .retrieve()
                .toBodilessEntity()
                .then();
        return guard.write(SERVICE, call, timeout);
    }
}
