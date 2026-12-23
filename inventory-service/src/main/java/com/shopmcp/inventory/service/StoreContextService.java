package com.shopmcp.inventory.service;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.shopmcp.inventory.client.VendorClient;
import com.shopmcp.inventory.client.dto.VendorSummaryDto;
import com.shopmcp.inventory.exception.VendorNotActiveException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class StoreContextService {

    private final VendorClient vendorClient;
    private final AsyncCache<String, String> approvedVendorIds;

    public StoreContextService(VendorClient vendorClient, AsyncCache<String, String> approvedVendorIds) {
        this.vendorClient = vendorClient;
        this.approvedVendorIds = approvedVendorIds;
    }

    public Mono<String> requireStoreId(String userId) {
        return Mono.deferContextual(context -> Mono.fromFuture(approvedVendorIds.get(userId,
                        (key, executor) -> resolveApproved(key).contextWrite(context).toFuture()), true))
                .switchIfEmpty(Mono.error(VendorNotActiveException::new));
    }

    private Mono<String> resolveApproved(String userId) {
        return vendorClient.findByUserId(userId)
                .filter(VendorSummaryDto::isApproved)
                .map(VendorSummaryDto::id);
    }
}
