package com.shopmcp.gateway.oauth2;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class AuthorizationStore {

    private static final int RANDOM_BYTES = 32;
    private static final long MAX_ENTRIES = 10_000;

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Duration requestTtl;
    private final Duration codeTtl;
    private final Cache<String, Expiring<AuthorizationRequest>> pendingRequests;
    private final Cache<String, Expiring<AuthorizationGrant>> codes;
    private final Cache<String, Expiring<GoogleLogin>> googleLogins;
    private final Cache<String, AuthorizationParameters> restarts;
    private final Cache<String, String> googleStateRequests;

    public AuthorizationStore(OAuth2Properties properties, Clock clock) {
        this.clock = clock;
        this.requestTtl = properties.authorizationRequestTtl();
        this.codeTtl = properties.authorizationCodeTtl();
        this.pendingRequests = Caffeine.newBuilder().expireAfterWrite(requestTtl).maximumSize(MAX_ENTRIES).build();
        this.codes = Caffeine.newBuilder().expireAfterWrite(codeTtl).maximumSize(MAX_ENTRIES).build();
        this.googleLogins = Caffeine.newBuilder().expireAfterWrite(requestTtl).maximumSize(MAX_ENTRIES).build();
        Duration restartTtl = properties.authorizationRestartTtl();
        this.restarts = Caffeine.newBuilder().expireAfterWrite(restartTtl).maximumSize(MAX_ENTRIES).build();
        this.googleStateRequests = Caffeine.newBuilder().expireAfterWrite(restartTtl).maximumSize(MAX_ENTRIES)
                .build();
    }

    public String newId() {
        byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public void savePending(AuthorizationRequest request, AuthorizationParameters parameters) {
        pendingRequests.put(request.id(), new Expiring<>(request, clock.instant().plus(requestTtl)));
        restarts.put(request.id(), parameters);
    }

    public Optional<AuthorizationParameters> restart(String requestId) {
        return requestId == null ? Optional.empty() : Optional.ofNullable(restarts.getIfPresent(requestId));
    }

    public Optional<String> requestIdForGoogleState(String state) {
        return state == null ? Optional.empty() : Optional.ofNullable(googleStateRequests.getIfPresent(state));
    }

    public void forgetRestart(String requestId) {
        restarts.invalidate(requestId);
    }

    public Optional<AuthorizationRequest> pending(String requestId) {
        return requestId == null ? Optional.empty()
                : live(Optional.ofNullable(pendingRequests.getIfPresent(requestId)));
    }

    public Optional<AuthorizationRequest> takePending(String requestId) {
        return requestId == null ? Optional.empty()
                : live(Optional.ofNullable(pendingRequests.asMap().remove(requestId)));
    }

    public String issueCode(AuthorizationGrant grant) {
        String code = newId();
        codes.put(code, new Expiring<>(grant, clock.instant().plus(codeTtl)));
        return code;
    }

    public Optional<AuthorizationGrant> redeemCode(String code) {
        return code == null ? Optional.empty() : live(Optional.ofNullable(codes.asMap().remove(code)));
    }

    public String saveGoogleLogin(GoogleLogin login) {
        String state = newId();
        googleLogins.put(state, new Expiring<>(login, clock.instant().plus(requestTtl)));
        googleStateRequests.put(state, login.requestId());
        return state;
    }

    public Optional<GoogleLogin> takeGoogleLogin(String state) {
        return state == null ? Optional.empty() : live(Optional.ofNullable(googleLogins.asMap().remove(state)));
    }

    private <T> Optional<T> live(Optional<Expiring<T>> entry) {
        Instant now = clock.instant();
        return entry.filter(value -> now.isBefore(value.expiresAt())).map(Expiring::value);
    }

    private record Expiring<T>(T value, Instant expiresAt) {
    }
}
