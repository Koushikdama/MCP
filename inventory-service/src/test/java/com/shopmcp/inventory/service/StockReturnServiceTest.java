package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.ORDER_ID;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_B;
import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.item;
import static com.shopmcp.inventory.support.Fixtures.reservation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.client.NotificationClient;
import com.shopmcp.inventory.client.ProductClient;
import com.shopmcp.inventory.dto.request.StockItemRequest;
import com.shopmcp.inventory.dto.request.StockReturnRequest;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.ReservationItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.exception.FieldViolation;
import com.shopmcp.inventory.exception.ProblemProperties;
import com.shopmcp.inventory.exception.ReservationNotActiveException;
import com.shopmcp.inventory.exception.ReservationNotFoundException;
import com.shopmcp.inventory.exception.ValidationException;
import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import com.shopmcp.inventory.support.Fixtures;
import com.shopmcp.inventory.support.TransactionStubs;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class StockReturnServiceTest {

    @Mock
    private StockTransactionRunner runner;

    @Mock
    private StockTransaction transaction;

    @Mock
    private NotificationClient notificationClient;

    @Mock
    private ProductClient productClient;

    private StockReturnService service;

    @BeforeEach
    void setUp() {
        TransactionStubs.runInside(runner, transaction);
        service = new StockReturnService(runner, new LowStockService(notificationClient),
                new BackInStockService(productClient), Fixtures.CLOCK);
    }

    @Test
    void returnWithoutReservationIsNotFound() {
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.returnStock(request(line(PRODUCT_A, 1)), USER_ID))
                .expectError(ReservationNotFoundException.class)
                .verify();
    }

    @Test
    void returnOfUnpaidReservationIsNotActive() {
        when(transaction.findReservation(ORDER_ID))
                .thenReturn(Mono.just(reservation(ReservationStatus.RESERVED, new ReservationItem(PRODUCT_A, 2))));

        StepVerifier.create(service.returnStock(request(line(PRODUCT_A, 1)), USER_ID))
                .expectError(ReservationNotActiveException.class)
                .verify();
    }

    @Test
    void invalidLinesAreRejectedWithTheirIndexAndNothingIsReturned() {
        when(transaction.findReservation(ORDER_ID))
                .thenReturn(Mono.just(reservation(ReservationStatus.COMMITTED, new ReservationItem(PRODUCT_A, 2))));

        StepVerifier.create(service.returnStock(request(line(PRODUCT_A, 3), line(PRODUCT_B, 1)), USER_ID))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOfSatisfying(ValidationException.class, validation ->
                                assertThat(validation.getProperties().get(ProblemProperties.ERRORS))
                                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                                        .extracting(violation -> ((FieldViolation) violation).field())
                                        .containsExactly("items[0]", "items[1]")))
                .verify();

        verify(transaction, never()).saveItem(any());
    }

    @Test
    void onlyLinesNotYetReturnedChangeStock() {
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.just(reservation(ReservationStatus.COMMITTED,
                new ReservationItem(PRODUCT_A, 2), new ReservationItem(PRODUCT_B, 1))));
        String returnedA = StockMovement.keyOf(ORDER_ID, PRODUCT_A, StockMovementType.RETURN);
        String returnedB = StockMovement.keyOf(ORDER_ID, PRODUCT_B, StockMovementType.RETURN);
        when(transaction.findExistingMovementIds(List.of(returnedA, returnedB)))
                .thenReturn(Mono.just(Set.of(returnedA)));
        when(transaction.findItems(List.of(PRODUCT_B)))
                .thenReturn(Mono.just(Map.of(PRODUCT_B, item(PRODUCT_B, 0, 0, 5, true))));

        StepVerifier.create(service.returnStock(request(line(PRODUCT_B, 1), line(PRODUCT_A, 2)), USER_ID))
                .assertNext(response -> {
                    assertThat(response.orderId()).isEqualTo(ORDER_ID);
                    assertThat(response.returnedItems()).isEqualTo(2);
                })
                .verifyComplete();

        ArgumentCaptor<InventoryItem> saved = ArgumentCaptor.forClass(InventoryItem.class);
        verify(transaction).saveItem(saved.capture());
        assertThat(saved.getValue().productId()).isEqualTo(PRODUCT_B);
        assertThat(saved.getValue().availableQuantity()).isEqualTo(1);
        assertThat(saved.getValue().lowStockNotified()).isTrue();
        ArgumentCaptor<StockMovement> movement = ArgumentCaptor.forClass(StockMovement.class);
        verify(transaction).createMovement(movement.capture());
        assertThat(movement.getValue().id()).isEqualTo(returnedB);
        assertThat(movement.getValue().quantityDelta()).isEqualTo(1);
    }

    @Test
    void orderReturnedBeforeTrackingLeavesNothingToReturn() {
        String returnId = "4f6a8b0c-2d3e-4f5a-9b1c-7d8e9f0a1b2c";
        String legacy = StockMovement.keyOf(ORDER_ID, PRODUCT_A, StockMovementType.RETURN);
        when(transaction.findReservation(ORDER_ID))
                .thenReturn(Mono.just(reservation(ReservationStatus.COMMITTED, new ReservationItem(PRODUCT_A, 2))));
        when(transaction.findExistingMovementIds(List.of(
                StockMovement.keyOf(returnId, PRODUCT_A, StockMovementType.RETURN), legacy)))
                .thenReturn(Mono.just(Set.of(legacy)));

        StepVerifier.create(service.returnStock(new StockReturnRequest(ORDER_ID, List.of(line(PRODUCT_A, 1)),
                        returnId), USER_ID))
                .expectError(ValidationException.class)
                .verify();
        verify(transaction, never()).saveItem(any());
    }

    private static StockReturnRequest request(StockItemRequest... lines) {
        return new StockReturnRequest(ORDER_ID, List.of(lines), null);
    }

    private static StockItemRequest line(String productId, int quantity) {
        return new StockItemRequest(productId, quantity);
    }
}
