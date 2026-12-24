package com.shopmcp.order.service;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.exception.VendorNotActiveException;
import java.util.Optional;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class StoreContextService {

    private final VendorClient vendorClient;
    private final AsyncCache<String, VendorSummaryDto> cache;

    public StoreContextService(VendorClient vendorClient, ClientProperties properties) {
        this.vendorClient = vendorClient;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(properties.vendorCacheTtl())
                .maximumSize(properties.vendorCacheSize())
                .buildAsync();
    }

    public Mono<String> requireOwnStoreId(String userId) {
        return requireOwnStore(userId).map(VendorSummaryDto::id);
    }

    public Mono<VendorSummaryDto> requireOwnStore(String userId) {
        return findStore(userId)
                .filter(VendorSummaryDto::isApproved)
                .switchIfEmpty(Mono.error(VendorNotActiveException::new));
    }

    public Mono<Optional<String>> findOwnStoreId(String userId) {
        return findStore(userId)
                .map(store -> Optional.of(store.id()))
                .onErrorResume(VendorNotActiveException.class, error -> Mono.just(Optional.empty()));
    }

    private Mono<VendorSummaryDto> findStore(String userId) {
        return Mono.fromFuture(() -> cache.get(userId, (key, executor) -> vendorClient.findByUserId(key).toFuture()));
    }
}
