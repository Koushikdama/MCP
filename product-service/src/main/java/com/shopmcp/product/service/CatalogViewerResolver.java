package com.shopmcp.product.service;

import com.shopmcp.product.dto.request.SearchScope;
import com.shopmcp.product.exception.DownstreamTimeoutException;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import com.shopmcp.product.exception.ErrorCode;
import com.shopmcp.product.exception.ShopException;
import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.security.CurrentUserResolver;
import com.shopmcp.product.security.Permission;
import java.util.Set;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class CatalogViewerResolver {

    private static final String STORE_REQUIRED = "Only a store owner can search their own store.";

    private final CurrentUserResolver currentUserResolver;
    private final VendorContextService vendorContextService;

    public CatalogViewerResolver(CurrentUserResolver currentUserResolver,
                                 VendorContextService vendorContextService) {
        this.currentUserResolver = currentUserResolver;
        this.vendorContextService = vendorContextService;
    }

    public Mono<CatalogViewer> forSearch(String vendorId) {
        Mono<CatalogViewer> viewer = resolve();
        return vendorId == null
                ? viewer.onErrorResume(CatalogViewerResolver::isDownstreamFailure,
                        error -> Mono.just(CatalogViewer.publicOnly()))
                : viewer;
    }

    public Mono<CatalogViewer> forScope(SearchScope scope, String vendorId) {
        return scope == SearchScope.MY_STORE ? forOwnStore() : forSearch(vendorId);
    }

    public Mono<CatalogViewer> forDetail() {
        return resolve();
    }

    private Mono<CatalogViewer> forOwnStore() {
        return currentUserResolver.currentUser()
                .filter(user -> user.permissions().contains(StorePermission.STORE_MANAGE))
                .switchIfEmpty(Mono.error(() -> new ShopException(ErrorCode.FORBIDDEN, STORE_REQUIRED)))
                .flatMap(vendorContextService::requireApprovedVendor)
                .map(vendor -> CatalogViewer.owner(vendor.id()));
    }

    private Mono<CatalogViewer> resolve() {
        return currentUserResolver.permissions().flatMap(granted -> {
            if (granted.contains(Permission.PRODUCTS_READ.value())) {
                return Mono.just(CatalogViewer.everything());
            }
            if (!managesStore(granted)) {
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

    private static boolean isDownstreamFailure(Throwable error) {
        return error instanceof DownstreamUnavailableException || error instanceof DownstreamTimeoutException;
    }

    private static boolean managesStore(Set<String> granted) {
        return granted.contains(StorePermission.STORE_MANAGE);
    }
}
