package com.shopmcp.product.service;

import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.security.CurrentUserResolver;
import com.shopmcp.product.security.Permission;
import java.util.Set;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class CatalogViewerResolver {

    private final CurrentUserResolver currentUserResolver;
    private final VendorContextService vendorContextService;

    public CatalogViewerResolver(CurrentUserResolver currentUserResolver,
                                 VendorContextService vendorContextService) {
        this.currentUserResolver = currentUserResolver;
        this.vendorContextService = vendorContextService;
    }

    public Mono<CatalogViewer> forSearch(String vendorId) {
        return resolve(vendorId != null);
    }

    public Mono<CatalogViewer> forDetail() {
        return resolve(true);
    }

    private Mono<CatalogViewer> resolve(boolean storeScopeRelevant) {
        return currentUserResolver.permissions().flatMap(granted -> {
            if (granted.contains(Permission.PRODUCTS_READ.value())) {
                return Mono.just(CatalogViewer.everything());
            }
            if (!storeScopeRelevant || !managesStore(granted)) {
                return Mono.just(CatalogViewer.publicOnly());
            }
            return currentUserResolver.optionalCurrentUser()
                    .flatMap(this::ownStore)
                    .defaultIfEmpty(CatalogViewer.publicOnly());
        });
    }

    private Mono<CatalogViewer> ownStore(CurrentUser user) {
        return vendorContextService.requireApprovedVendor(user)
                .map(vendor -> CatalogViewer.owner(vendor.id()))
                .onErrorResume(VendorNotActiveException.class, error -> Mono.just(CatalogViewer.publicOnly()));
    }

    private static boolean managesStore(Set<String> granted) {
        return granted.contains(StorePermission.STORE_MANAGE);
    }
}
