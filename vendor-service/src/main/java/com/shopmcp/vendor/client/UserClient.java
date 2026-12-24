package com.shopmcp.vendor.client;

import com.shopmcp.vendor.client.dto.RoleChangeRequestDto;
import com.shopmcp.vendor.client.dto.UserSummaryDto;
import com.shopmcp.vendor.config.DownstreamProperties;
import com.shopmcp.vendor.config.ServiceUrls;
import com.shopmcp.vendor.exception.DownstreamUnavailableException;
import com.shopmcp.vendor.exception.LinkedUserNotFoundException;
import com.shopmcp.vendor.security.SystemRole;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Component
public class UserClient {

    public static final String SERVICE_NAME = "user-service";
    private static final String ROLES_PATH = "/internal/users/{userId}/roles";

    private final WebClient webClient;
    private final DownstreamGuard downstreamGuard;
    private final Duration timeout;

    public UserClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls,
                      DownstreamGuard downstreamGuard, DownstreamProperties downstreamProperties) {
        this.webClient = webClientFactory.create(serviceUrls.userService(),
                downstreamProperties.responseTimeout());
        this.downstreamGuard = downstreamGuard;
        this.timeout = downstreamProperties.timeout();
    }

    public Mono<UserSummaryDto> grantVendorRole(String userId) {
        Mono<UserSummaryDto> call = webClient.post()
                .uri(ROLES_PATH, userId)
                .bodyValue(RoleChangeRequestDto.grant(SystemRole.VENDOR.name()))
                .retrieve()
                .bodyToMono(UserSummaryDto.class)
                .onErrorMap(WebClientResponseException.NotFound.class, LinkedUserNotFoundException::new);
        return downstreamGuard.idempotentWrite(SERVICE_NAME, call, timeout)
                .onErrorMap(DownstreamErrors::isServerError,
                        error -> new DownstreamUnavailableException(SERVICE_NAME, error));
    }
}
