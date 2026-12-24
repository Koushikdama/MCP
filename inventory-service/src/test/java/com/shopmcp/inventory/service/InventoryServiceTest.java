package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.OTHER_VENDOR_ID;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_B;
import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;
import static com.shopmcp.inventory.support.Fixtures.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.client.NotificationClient;
import com.shopmcp.inventory.client.ProductClient;
import com.shopmcp.inventory.dto.request.AdjustStockRequest;
import com.shopmcp.inventory.dto.request.CreateInventoryRequest;
import com.shopmcp.inventory.dto.request.RestockRequest;
import com.shopmcp.inventory.dto.request.UpdateThresholdRequest;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.MovementReferenceType;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.exception.InvalidStockAdjustmentException;
import com.shopmcp.inventory.exception.InventoryAlreadyExistsException;
import com.shopmcp.inventory.exception.InventoryNotFoundException;
import com.shopmcp.inventory.repository.DocumentAlreadyExistsException;
import com.shopmcp.inventory.repository.InventoryFilter;
import com.shopmcp.inventory.repository.InventoryItemRepository;
import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import com.shopmcp.inventory.support.Fixtures;
import com.shopmcp.inventory.support.TransactionStubs;
import com.shopmcp.inventory.validation.InventorySort;
import com.shopmcp.inventory.web.PageQuery;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    private StockTransactionRunner runner;

    @Mock
    private StockTransaction transaction;

    @Mock
    private InventoryItemRepository inventoryItems;

    @Mock
    private NotificationClient notificationClient;

    @Mock
    private ProductClient productClient;

    private InventoryService service;

    @BeforeEach
    void setUp() {
        service = new InventoryService(runner, inventoryItems, new LowStockService(notificationClient),
                new BackInStockService(productClient),
                Fixtures.properties(), Fixtures.CLOCK);
    }

    @Test
    void createWritesTheRecordAndAnInitialMovement() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.empty());

        StepVerifier.create(service.create(new CreateInventoryRequest(PRODUCT_A, VENDOR_ID, 50, null), USER_ID))
                .assertNext(dto -> {
                    assertThat(dto.availableQuantity()).isEqualTo(50);
                    assertThat(dto.reservedQuantity()).isZero();
                    assertThat(dto.lowStockThreshold()).isEqualTo(5);
                })
                .verifyComplete();

        verify(transaction).createItem(any(InventoryItem.class));
        ArgumentCaptor<StockMovement> movement = ArgumentCaptor.forClass(StockMovement.class);
        verify(transaction).createMovement(movement.capture());
        assertThat(movement.getValue().type()).isEqualTo(StockMovementType.INITIAL);
        assertThat(movement.getValue().referenceType()).isEqualTo(MovementReferenceType.PRODUCT);
        assertThat(movement.getValue().id()).isEqualTo(PRODUCT_A + "_" + PRODUCT_A + "_INITIAL");
    }

    @Test
    void createRejectsASecondRecordForTheSameProduct() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 1, 0, 5, false)));

        StepVerifier.create(service.create(new CreateInventoryRequest(PRODUCT_A, VENDOR_ID, 50, 5), USER_ID))
                .expectError(InventoryAlreadyExistsException.class)
                .verify();

        verify(transaction, never()).createItem(any());
    }

    @Test
    void createMapsAConcurrentDuplicateToAlreadyExists() {
        when(runner.run(any())).thenReturn(Mono.error(new DocumentAlreadyExistsException(new RuntimeException())));

        StepVerifier.create(service.create(new CreateInventoryRequest(PRODUCT_A, VENDOR_ID, 50, 5), USER_ID))
                .expectError(InventoryAlreadyExistsException.class)
                .verify();
    }

    @Test
    void availabilityCollapsesDuplicateIds() {
        when(inventoryItems.findByProductIds(List.of(PRODUCT_A, PRODUCT_B)))
                .thenReturn(Flux.just(item(PRODUCT_A, 0, 2, 5, true)));

        StepVerifier.create(service.availability(List.of(PRODUCT_A, PRODUCT_B, PRODUCT_A)))
                .assertNext(availability -> {
                    assertThat(availability.productId()).isEqualTo(PRODUCT_A);
                    assertThat(availability.inStock()).isFalse();
                })
                .verifyComplete();
    }

    @Test
    void ownerCannotReadAnotherStoresRecordButStaffCan() {
        when(inventoryItems.findByProductId(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 9, 0, 5, false)));

        StepVerifier.create(service.get(InventoryScope.ownStore(USER_ID, OTHER_VENDOR_ID), PRODUCT_A))
                .expectError(InventoryNotFoundException.class)
                .verify();
        StepVerifier.create(service.get(InventoryScope.ownStore(USER_ID, VENDOR_ID), PRODUCT_A))
                .assertNext(response -> assertThat(response.availableQuantity()).isEqualTo(9))
                .verifyComplete();
        StepVerifier.create(service.get(InventoryScope.allStores(USER_ID), PRODUCT_A))
                .assertNext(response -> assertThat(response.vendorId()).isEqualTo(VENDOR_ID))
                .verifyComplete();
    }

    @Test
    void ownerListIsForcedToTheirStoreWhateverVendorIdIsRequested() {
        PageQuery page = PageQuery.of(0, 20);
        InventoryFilter filter = new InventoryFilter(VENDOR_ID, true);
        when(inventoryItems.find(filter, InventorySort.DEFAULT, page))
                .thenReturn(Flux.just(item(PRODUCT_A, 3, 0, 5, true)));
        when(inventoryItems.count(filter)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.list(InventoryScope.ownStore(USER_ID, VENDOR_ID), OTHER_VENDOR_ID, true,
                        InventorySort.DEFAULT, page))
                .assertNext(response -> {
                    assertThat(response.totalElements()).isEqualTo(1);
                    assertThat(response.content()).singleElement()
                            .satisfies(entry -> assertThat(entry.lowStock()).isTrue());
                })
                .verifyComplete();
    }

    @Test
    void staffListUsesTheRequestedVendorFilter() {
        PageQuery page = PageQuery.of(0, 20);
        InventoryFilter everyStore = new InventoryFilter(null, false);
        InventoryFilter oneStore = new InventoryFilter(OTHER_VENDOR_ID, false);
        when(inventoryItems.find(everyStore, InventorySort.DEFAULT, page))
                .thenReturn(Flux.just(item(PRODUCT_A, 3, 0, 5, false), item(PRODUCT_B, 4, 0, 5, false)));
        when(inventoryItems.count(everyStore)).thenReturn(Mono.just(2L));
        when(inventoryItems.find(oneStore, InventorySort.DEFAULT, page)).thenReturn(Flux.empty());
        when(inventoryItems.count(oneStore)).thenReturn(Mono.just(0L));

        StepVerifier.create(service.list(InventoryScope.allStores(USER_ID), null, false, InventorySort.DEFAULT, page))
                .assertNext(response -> assertThat(response.totalElements()).isEqualTo(2))
                .verifyComplete();
        StepVerifier.create(service.list(InventoryScope.allStores(USER_ID), OTHER_VENDOR_ID, false,
                        InventorySort.DEFAULT, page))
                .assertNext(response -> assertThat(response.content()).isEmpty())
                .verifyComplete();
    }

    @Test
    void restockOfAnotherVendorsProductIsNotFound() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 3, 0, 5, false)));

        StepVerifier.create(service.restock(OTHER_VENDOR_ID, PRODUCT_A, new RestockRequest(5, null), USER_ID))
                .expectError(InventoryNotFoundException.class)
                .verify();

        verify(transaction, never()).saveItem(any());
    }

    @Test
    void restockAboveTheMaximumIsRejected() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 999_999, 0, 5, false)));

        StepVerifier.create(service.restock(VENDOR_ID, PRODUCT_A, new RestockRequest(2, null), USER_ID))
                .expectError(InvalidStockAdjustmentException.class)
                .verify();
    }

    @Test
    void restockRecordsAMovementAndResetsTheLowStockFlag() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 3, 0, 5, true)));

        StepVerifier.create(service.restock(VENDOR_ID, PRODUCT_A, new RestockRequest(25, "Diwali"), USER_ID))
                .assertNext(response -> {
                    assertThat(response.availableQuantity()).isEqualTo(28);
                    assertThat(response.lowStock()).isFalse();
                    assertThat(response.updatedAt()).isEqualTo(Fixtures.NOW);
                })
                .verifyComplete();

        ArgumentCaptor<InventoryItem> saved = ArgumentCaptor.forClass(InventoryItem.class);
        verify(transaction).saveItem(saved.capture());
        assertThat(saved.getValue().lowStockNotified()).isFalse();
        ArgumentCaptor<StockMovement> movement = ArgumentCaptor.forClass(StockMovement.class);
        verify(transaction).createMovement(movement.capture());
        assertThat(movement.getValue())
                .extracting(StockMovement::type, StockMovement::quantityDelta, StockMovement::availableAfter,
                        StockMovement::referenceId, StockMovement::note, StockMovement::performedBy)
                .containsExactly(StockMovementType.RESTOCK, 25, 28, null, "Diwali", USER_ID);
        verify(notificationClient, never()).send(any());
    }

    @Test
    void adjustToTheCurrentValueIsRejected() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 5, 0, 5, false)));

        StepVerifier.create(service.adjust(VENDOR_ID, PRODUCT_A, new AdjustStockRequest(5, "Recount"), USER_ID))
                .expectError(InvalidStockAdjustmentException.class)
                .verify();
    }

    @Test
    void adjustIntoLowStockNotifiesTheVendorOnce() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 5, 1, 5, false)));
        when(notificationClient.send(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.adjust(VENDOR_ID, PRODUCT_A, new AdjustStockRequest(3, "Damaged"), USER_ID))
                .assertNext(response -> {
                    assertThat(response.availableQuantity()).isEqualTo(3);
                    assertThat(response.reservedQuantity()).isEqualTo(1);
                    assertThat(response.lowStock()).isTrue();
                })
                .verifyComplete();

        ArgumentCaptor<StockMovement> movement = ArgumentCaptor.forClass(StockMovement.class);
        verify(transaction).createMovement(movement.capture());
        assertThat(movement.getValue().quantityDelta()).isEqualTo(-2);
        assertThat(movement.getValue().note()).isEqualTo("Damaged");
        verify(notificationClient).send(any());
    }

    @Test
    void thresholdChangeWritesNoMovement() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findItem(PRODUCT_A)).thenReturn(Mono.just(item(PRODUCT_A, 48, 2, 5, false)));

        StepVerifier.create(service.updateThreshold(VENDOR_ID, PRODUCT_A, new UpdateThresholdRequest(10)))
                .assertNext(response -> assertThat(response.lowStockThreshold()).isEqualTo(10))
                .verifyComplete();

        verify(transaction, never()).createMovement(any());
        verify(notificationClient, never()).send(any());
    }
}
