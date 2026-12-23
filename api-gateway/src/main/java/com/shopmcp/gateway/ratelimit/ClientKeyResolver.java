package com.shopmcp.gateway.ratelimit;

import java.net.InetSocketAddress;
import java.security.Principal;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class ClientKeyResolver {

    private static final String IP_PREFIX = "ip:";
    private static final String USER_PREFIX = "user:";
    private static final String UNKNOWN_IP = "unknown";

    public Mono<String> ipKey(ServerWebExchange exchange) {
        return Mono.just(IP_PREFIX + clientIp(exchange));
    }

    public Mono<String> userKey(ServerWebExchange exchange) {
        return exchange.getPrincipal()
                .map(Principal::getName)
                .map(userId -> USER_PREFIX + userId)
                .switchIfEmpty(ipKey(exchange));
    }

    private static String clientIp(ServerWebExchange exchange) {
        return Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                .map(InetSocketAddress::getAddress)
                .map(address -> address.getHostAddress())
                .orElse(UNKNOWN_IP);
    }
}
