package com.shopmcp.product.service;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.security.CurrentUser;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class VendorContextService {

    private final VendorClient vendorClient;
    private final AsyncCache<String, VendorSummaryDto> vendorCache;

    public VendorContextService(VendorClient vendorClient, AsyncCache<String, VendorSummaryDto> vendorCache) {
        this.vendorClient = vendorClient;
        this.vendorCache = vendorCache;
    }

    public Mono<VendorSummaryDto> requireApprovedVendor(CurrentUser user) {
        return Mono.deferContextual(context -> Mono.fromFuture(() -> vendorCache.get(user.userId(),
                                (userId, executor) -> vendorClient.findByUserId(userId)
                                        .contextWrite(context)
                                        .toFuture()),
                        true))
                .filter(VendorSummaryDto::isApproved)
                .switchIfEmpty(Mono.error(VendorNotActiveException::new));
    }
}
