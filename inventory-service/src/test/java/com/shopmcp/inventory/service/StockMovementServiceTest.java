package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.OTHER_VENDOR_ID;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;
import static com.shopmcp.inventory.support.Fixtures.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.dto.request.MovementFilter;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.MovementReference;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.exception.InventoryNotFoundException;
import com.shopmcp.inventory.repository.InventoryItemRepository;
import com.shopmcp.inventory.repository.StockMovementRepository;
import com.shopmcp.inventory.web.PageQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class StockMovementServiceTest {

    private static final MovementFilter NO_FILTER = new MovementFilter(null, null, null);
    private static final PageQuery PAGE = PageQuery.of(0, 20);

    @Mock
    private InventoryItemRepository inventoryItems;

    @Mock
    private StockMovementRepository movements;

    private StockMovementService service;

    @BeforeEach
    void setUp() {
        service = new StockMovementService(inventoryItems, movements);
    }

    @Test
    void ownerCannotReadMovementsOfAnotherStoresProduct() {
        when(inventoryItems.findByProductId(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 1, 0, 5, false)));

        StepVerifier.create(service.find(InventoryScope.ownStore(USER_ID, OTHER_VENDOR_ID), PRODUCT_A, NO_FILTER, PAGE))
                .expectError(InventoryNotFoundException.class)
                .verify();

        verify(movements, never()).find(any(), any(), any(), any());
    }

    @Test
    void ownerMovementsAreScopedToTheirStore() {
        InventoryItem item = item(PRODUCT_A, 1, 0, 5, false);
        when(inventoryItems.findByProductId(PRODUCT_A)).thenReturn(Mono.just(item));
        when(movements.find(PRODUCT_A, VENDOR_ID, NO_FILTER, PAGE)).thenReturn(Flux.just(StockMovement.of(item,
                StockMovementType.RESTOCK, 1, 0, MovementReference.manual(), null, null)));
        when(movements.count(PRODUCT_A, VENDOR_ID, NO_FILTER)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.find(InventoryScope.ownStore(USER_ID, VENDOR_ID), PRODUCT_A, NO_FILTER, PAGE))
                .assertNext(page -> assertThat(page.content()).singleElement()
                        .satisfies(movement -> assertThat(movement.type()).isEqualTo(StockMovementType.RESTOCK)))
                .verifyComplete();
    }

    @Test
    void staffMovementsOfUnknownProductAreNotFound() {
        when(inventoryItems.findByProductId(PRODUCT_A)).thenReturn(Mono.empty());

        StepVerifier.create(service.find(InventoryScope.allStores(USER_ID), PRODUCT_A, NO_FILTER, PAGE))
                .expectError(InventoryNotFoundException.class)
                .verify();
    }

    @Test
    void staffMovementsAreNotStoreScoped() {
        when(inventoryItems.findByProductId(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 1, 0, 5, false)));
        when(movements.find(PRODUCT_A, null, NO_FILTER, PAGE)).thenReturn(Flux.empty());
        when(movements.count(PRODUCT_A, null, NO_FILTER)).thenReturn(Mono.just(0L));

        StepVerifier.create(service.find(InventoryScope.allStores(USER_ID), PRODUCT_A, NO_FILTER, PAGE))
                .assertNext(page -> assertThat(page.totalElements()).isZero())
                .verifyComplete();
    }
}
