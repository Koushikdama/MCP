package com.shopmcp.vendor.client;

import com.shopmcp.vendor.security.CurrentUser;
import com.shopmcp.vendor.security.InternalHeaders;
import com.shopmcp.vendor.web.CorrelationId;
import io.netty.channel.ChannelOption;
import java.time.Duration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

public class InternalWebClientFactory {

    public static final int CONNECT_TIMEOUT_MILLIS = 1_000;
    public static final Duration DEFAULT_RESPONSE_TIMEOUT = Duration.ofSeconds(3);

    private final WebClient.Builder builder;

    public InternalWebClientFactory(WebClient.Builder builder) {
        this.builder = builder;
    }

    public WebClient create(String baseUrl) {
        return create(baseUrl, DEFAULT_RESPONSE_TIMEOUT);
    }

    public WebClient create(String baseUrl, Duration responseTimeout) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
                .responseTimeout(responseTimeout);
        return builder.clone()
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .filter(propagateContext())
                .build();
    }

    static ExchangeFilterFunction propagateContext() {
        return (request, next) -> Mono.deferContextual(context -> {
            ClientRequest.Builder withCorrelation = ClientRequest.from(request);
            CorrelationId.from(context).ifPresent(id -> withCorrelation.header(CorrelationId.HEADER, id));
            return ReactiveSecurityContextHolder.getContext()
                    .mapNotNull(SecurityContext::getAuthentication)
                    .mapNotNull(Authentication::getPrincipal)
                    .ofType(CurrentUser.class)
                    .map(CurrentUser::userId)
                    .map(userId -> withCorrelation.header(InternalHeaders.USER_ID, userId))
                    .defaultIfEmpty(withCorrelation)
                    .flatMap(built -> next.exchange(built.build()));
        });
    }
}
