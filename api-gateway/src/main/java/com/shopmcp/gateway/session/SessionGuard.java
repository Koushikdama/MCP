package com.shopmcp.gateway.session;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shopmcp.gateway.client.UserAuthClient;
import com.shopmcp.gateway.client.dto.SessionStatusResponse;
import com.shopmcp.gateway.config.SessionCheckProperties;
import com.shopmcp.gateway.exception.ShopException;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class SessionGuard {

    public static final String REVOKED_MESSAGE = "The access token was revoked.";
    private static final Logger log = LoggerFactory.getLogger(SessionGuard.class);
    private static final String AUTH_TIME = "auth_time";
    private static final String USER_NOT_FOUND = "USER_NOT_FOUND";
    private static final long MAX_ENTRIES = 100_000;

    private final UserAuthClient userAuthClient;
    private final Cache<String, SessionStatusResponse> statuses;

    public SessionGuard(UserAuthClient userAuthClient, SessionCheckProperties properties) {
        this.userAuthClient = userAuthClient;
        this.statuses = Caffeine.newBuilder().expireAfterWrite(properties.cacheTtl()).maximumSize(MAX_ENTRIES)
                .build();
    }

    public Mono<Jwt> check(Jwt jwt) {
        String userId = jwt.getSubject();
        if (userId == null) {
            return Mono.error(new BadJwtException(REVOKED_MESSAGE));
        }
        return status(userId)
                .flatMap(status -> isRevoked(jwt, status) ? Mono.error(new BadJwtException(REVOKED_MESSAGE))
                        : Mono.just(jwt))
                .switchIfEmpty(Mono.just(jwt));
    }

    public void forget(String userId) {
        statuses.invalidate(userId);
    }

    private Mono<SessionStatusResponse> status(String userId) {
        SessionStatusResponse cached = statuses.getIfPresent(userId);
        if (cached != null) {
            return Mono.just(cached);
        }
        return userAuthClient.sessionStatus(userId)
                .doOnNext(status -> statuses.put(userId, status))
                .onErrorResume(ShopException.class, error -> unknownStatus(userId, error));
    }

    private static Mono<SessionStatusResponse> unknownStatus(String userId, ShopException error) {
        if (USER_NOT_FOUND.equals(error.getCode())) {
            return Mono.error(new BadJwtException(REVOKED_MESSAGE));
        }
        log.atWarn().setMessage("Session status unavailable, accepting the signed token")
                .addKeyValue("userId", userId).addKeyValue("code", error.getCode()).log();
        return Mono.empty();
    }

    private static boolean isRevoked(Jwt jwt, SessionStatusResponse status) {
        return status.disabled() || signedInAt(jwt)
                .map(signedIn -> signedIn.getEpochSecond() < status.tokensValidAfter())
                .orElse(true);
    }

    private static Optional<Instant> signedInAt(Jwt jwt) {
        Object authTime = jwt.getClaims().get(AUTH_TIME);
        if (authTime instanceof Instant instant) {
            return Optional.of(instant);
        }
        if (authTime instanceof Number seconds) {
            return Optional.of(Instant.ofEpochSecond(seconds.longValue()));
        }
        return Optional.ofNullable(jwt.getIssuedAt());
    }
}
