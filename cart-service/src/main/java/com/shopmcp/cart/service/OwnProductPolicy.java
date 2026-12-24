package com.shopmcp.cart.service;

import com.shopmcp.cart.client.VendorClient;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.exception.OwnProductException;
import com.shopmcp.cart.security.GatewayPermissions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class OwnProductPolicy {

    private static final String STORE_MANAGE = "store:manage";
    private static final Logger log = LoggerFactory.getLogger(OwnProductPolicy.class);

    private final VendorClient vendorClient;

    public OwnProductPolicy(VendorClient vendorClient) {
        this.vendorClient = vendorClient;
    }

    public Mono<Void> requireOtherStore(String userId, ProductSnapshotDto product) {
        return GatewayPermissions.current()
                .filter(permissions -> permissions.contains(STORE_MANAGE))
                .flatMap(permissions -> vendorClient.findByUserId(userId))
                .onErrorResume(DownstreamFailures::isDownstreamFailure, error -> {
                    log.atWarn().setMessage("Own product check left to checkout, vendor-service unavailable")
                            .addKeyValue("productId", product.id())
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                })
                .filter(store -> store.id().equals(product.vendorId()))
                .flatMap(store -> Mono.error(new OwnProductException(product.name())));
    }
}
