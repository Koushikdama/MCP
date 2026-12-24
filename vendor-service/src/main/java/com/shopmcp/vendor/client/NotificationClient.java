package com.shopmcp.vendor.client;

import com.shopmcp.vendor.client.dto.NotificationRequestDto;
import com.shopmcp.vendor.config.DownstreamProperties;
import com.shopmcp.vendor.config.ServiceUrls;
import com.shopmcp.vendor.exception.DownstreamUnavailableException;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class NotificationClient {

    public static final String SERVICE_NAME = "notification-service";
    private static final String NOTIFICATIONS_PATH = "/internal/notifications";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;
    private final Duration timeout;

    public NotificationClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                              DownstreamGuard downstreamGuard, DownstreamProperties downstreamProperties) {
        this.webClient = webClientFactory.create(serviceUrls.notificationService(),
                downstreamProperties.responseTimeout());
        this.downstreamGuard = downstreamGuard;
        this.timeout = downstreamProperties.timeout();
    }

    public Mono<Void> send(NotificationRequestDto request) {
        Mono<Void> call = webClient.post()
                .uri(NOTIFICATIONS_PATH)
                .bodyValue(request)
                .retrieve()
                .toBodilessEntity()
                .then();
        return downstreamGuard.write(SERVICE_NAME, call, timeout)
                .onErrorMap(DownstreamErrors::isServerError,
                        error -> new DownstreamUnavailableException(SERVICE_NAME, error));
    }
}
