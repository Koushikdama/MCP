package com.shopmcp.order.service;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.exception.VendorNotActiveException;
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
        return Mono.fromFuture(() -> cache.get(userId, (key, executor) -> vendorClient.findByUserId(key).toFuture()))
                .filter(VendorSummaryDto::isApproved)
                .map(VendorSummaryDto::id)
                .switchIfEmpty(Mono.error(VendorNotActiveException::new));
    }
}
