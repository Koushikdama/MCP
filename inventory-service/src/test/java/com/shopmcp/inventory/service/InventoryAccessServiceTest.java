package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.exception.ShopException;
import com.shopmcp.inventory.exception.VendorNotActiveException;
import com.shopmcp.inventory.security.CurrentUser;
import com.shopmcp.inventory.security.CurrentUserResolver;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class InventoryAccessServiceTest {

    private static final String INVENTORY_READ = "inventory:read";

    @Mock
    private CurrentUserResolver currentUserResolver;

    @Mock
    private StoreContextService storeContextService;

    private InventoryAccessService service;

    @BeforeEach
    void setUp() {
        service = new InventoryAccessService(currentUserResolver, storeContextService);
    }

    @Test
    void inventoryReadSeesEveryStoreEvenWhenTheCallerAlsoOwnsOne() {
        signedInWith(INVENTORY_READ, StorePermissions.STORE_MANAGE);

        StepVerifier.create(service.readScope())
                .assertNext(scope -> {
                    assertThat(scope.coversAllStores()).isTrue();
                    assertThat(scope.userId()).isEqualTo(USER_ID);
                })
                .verifyComplete();

        verify(storeContextService, never()).requireStoreId(anyString());
    }

    @Test
    void storeOwnerReadsAndWritesOnlyTheirOwnStore() {
        signedInWith(StorePermissions.STORE_MANAGE);
        when(storeContextService.requireStoreId(USER_ID)).thenReturn(Mono.just(VENDOR_ID));

        StepVerifier.create(service.readScope())
                .expectNext(InventoryScope.ownStore(USER_ID, VENDOR_ID))
                .verifyComplete();
        StepVerifier.create(service.writeScope())
                .expectNext(InventoryScope.ownStore(USER_ID, VENDOR_ID))
                .verifyComplete();
    }

    @Test
    void writesNeedAnApprovedStoreEvenForStaff() {
        signedInWith(INVENTORY_READ, StorePermissions.STORE_MANAGE);
        when(storeContextService.requireStoreId(USER_ID)).thenReturn(Mono.error(new VendorNotActiveException()));

        StepVerifier.create(service.writeScope()).expectError(VendorNotActiveException.class).verify();
    }

    @Test
    void callerWithoutAnInventoryPermissionIsForbidden() {
        signedInWith(INVENTORY_READ);

        StepVerifier.create(service.writeScope())
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOfSatisfying(ShopException.class,
                        shopException -> assertThat(shopException.getCode()).isEqualTo("FORBIDDEN")))
                .verify();
        verify(storeContextService, never()).requireStoreId(anyString());
    }

    private void signedInWith(String... permissions) {
        when(currentUserResolver.currentUser()).thenReturn(Mono.just(new CurrentUser(USER_ID, null, null,
                Set.of("USER"), Set.of(permissions))));
    }
}
