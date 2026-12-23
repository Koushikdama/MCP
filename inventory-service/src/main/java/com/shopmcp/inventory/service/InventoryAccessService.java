package com.shopmcp.inventory.service;

import com.shopmcp.inventory.exception.ErrorCode;
import com.shopmcp.inventory.exception.ShopException;
import com.shopmcp.inventory.security.CurrentUser;
import com.shopmcp.inventory.security.CurrentUserResolver;
import com.shopmcp.inventory.security.Permission;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class InventoryAccessService {

    private final CurrentUserResolver currentUserResolver;
    private final StoreContextService storeContextService;

    public InventoryAccessService(CurrentUserResolver currentUserResolver, StoreContextService storeContextService) {
        this.currentUserResolver = currentUserResolver;
        this.storeContextService = storeContextService;
    }

    public Mono<InventoryScope> readScope() {
        return currentUserResolver.currentUser()
                .flatMap(user -> user.hasPermission(Permission.INVENTORY_READ)
                        ? Mono.just(InventoryScope.allStores(user.userId()))
                        : ownStore(user));
    }

    public Mono<InventoryScope> writeScope() {
        return currentUserResolver.currentUser().flatMap(this::ownStore);
    }

    private Mono<InventoryScope> ownStore(CurrentUser user) {
        if (!user.permissions().contains(StorePermissions.STORE_MANAGE)) {
            return Mono.error(new ShopException(ErrorCode.FORBIDDEN,
                    "You do not have access to this inventory."));
        }
        return storeContextService.requireStoreId(user.userId())
                .map(vendorId -> InventoryScope.ownStore(user.userId(), vendorId));
    }
}
