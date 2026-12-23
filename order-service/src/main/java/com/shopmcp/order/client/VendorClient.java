package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.exception.VendorNotActiveException;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class VendorClient {

    static final String SERVICE = "vendor-service";
    private static final String BY_USER_PATH = "/internal/vendors/by-user/{userId}";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public VendorClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                        ClientProperties properties) {
        this.webClient = factory.create(urls.vendorService());
        this.guard = guard;
        this.timeout = properties.defaultTimeout();
    }

    public Mono<VendorSummaryDto> findByUserId(String userId) {
        Mono<VendorSummaryDto> call = webClient.get().uri(BY_USER_PATH, userId)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.NOT_FOUND),
                        response -> response.releaseBody().then(Mono.error(new VendorNotActiveException())))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(VendorSummaryDto.class)
                .switchIfEmpty(Mono.error(VendorNotActiveException::new));
        return guard.read(SERVICE, call, timeout);
    }
}
