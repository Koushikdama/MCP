package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.NOW;
import static com.shopmcp.inventory.support.Fixtures.ORDER_ID;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_B;
import static com.shopmcp.inventory.support.Fixtures.RESERVATION_ID;
import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.item;
import static com.shopmcp.inventory.support.Fixtures.reservation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.client.NotificationClient;
import com.shopmcp.inventory.client.ProductClient;
import com.shopmcp.inventory.client.dto.NotificationRequestDto;
import com.shopmcp.inventory.dto.request.CreateReservationRequest;
import com.shopmcp.inventory.dto.request.StockItemRequest;
import com.shopmcp.inventory.dto.response.UnavailableItemDto;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.MovementReferenceType;
import com.shopmcp.inventory.entity.ReservationItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.exception.InsufficientStockException;
import com.shopmcp.inventory.exception.ReservationNotActiveException;
import com.shopmcp.inventory.exception.ReservationNotFoundException;
import com.shopmcp.inventory.repository.StockReservationRepository;
import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import com.shopmcp.inventory.support.Fixtures;
import com.shopmcp.inventory.support.TransactionStubs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ReservationServiceTest {

    @Mock
    private StockTransactionRunner runner;

    @Mock
    private StockTransaction transaction;

    @Mock
    private StockReservationRepository reservations;

    @Mock
    private NotificationClient notificationClient;

    @Mock
    private ProductClient productClient;

    private SimpleMeterRegistry meterRegistry;
    private ReservationService service;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        service = new ReservationService(runner, reservations, new LowStockService(notificationClient),
                new BackInStockService(productClient),
                Fixtures.properties(), Fixtures.CLOCK, meterRegistry);
    }

    @Test
    void reserveHoldsEveryLineInProductOrder() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.empty());
        when(transaction.findItems(List.of(PRODUCT_A, PRODUCT_B))).thenReturn(Mono.just(Map.of(
                PRODUCT_A, item(PRODUCT_A, 50, 0, 5, false),
                PRODUCT_B, item(PRODUCT_B, 20, 0, 5, false))));

        StepVerifier.create(service.reserve(request(line(PRODUCT_B, 1), line(PRODUCT_A, 2)), USER_ID))
                .assertNext(result -> {
                    assertThat(result.created()).isTrue();
                    assertThat(result.reservation().status()).isEqualTo(ReservationStatus.RESERVED);
                    assertThat(result.reservation().expiresAt()).isEqualTo(NOW.plusSeconds(900));
                    assertThat(result.reservation().items()).extracting("productId")
                            .containsExactly(PRODUCT_A, PRODUCT_B);
                })
                .verifyComplete();

        ArgumentCaptor<InventoryItem> saved = ArgumentCaptor.forClass(InventoryItem.class);
        verify(transaction, times(2)).saveItem(saved.capture());
        assertThat(saved.getAllValues())
                .extracting(InventoryItem::productId, InventoryItem::availableQuantity, InventoryItem::reservedQuantity)
                .containsExactly(tuple(PRODUCT_A, 48, 2),
                        tuple(PRODUCT_B, 19, 1));
        ArgumentCaptor<StockMovement> movements = ArgumentCaptor.forClass(StockMovement.class);
        verify(transaction, times(2)).createMovement(movements.capture());
        assertThat(movements.getAllValues()).allSatisfy(movement -> {
            assertThat(movement.type()).isEqualTo(StockMovementType.RESERVE);
            assertThat(movement.referenceType()).isEqualTo(MovementReferenceType.RESERVATION);
            assertThat(movement.performedBy()).isEqualTo(USER_ID);
        });
        verify(transaction).createReservation(any(StockReservation.class));
    }

    @Test
    void reserveReportsEveryShortLineAndWritesNothing() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.empty());
        when(transaction.findItems(List.of(PRODUCT_A, PRODUCT_B)))
                .thenReturn(Mono.just(Map.of(PRODUCT_A, item(PRODUCT_A, 3, 0, 5, false))));

        StepVerifier.create(service.reserve(request(line(PRODUCT_A, 5), line(PRODUCT_B, 1)), USER_ID))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOfSatisfying(InsufficientStockException.class, insufficient ->
                                assertThat(insufficient.getUnavailableItems()).containsExactly(
                                        new UnavailableItemDto(PRODUCT_A, 5, 3),
                                        new UnavailableItemDto(PRODUCT_B, 1, 0))))
                .verify();

        verify(transaction, never()).saveItem(any());
        verify(transaction, never()).createReservation(any());
        assertThat(meterRegistry.counter(ReservationService.FAILURE_METRIC).count()).isEqualTo(1.0);
    }

    @Test
    void reserveReplaysAnExistingReservationWithoutHoldingStock() {
        TransactionStubs.runInside(runner, transaction);
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.just(
                reservation(ReservationStatus.RELEASED, new ReservationItem(PRODUCT_A, 2))));

        StepVerifier.create(service.reserve(request(line(PRODUCT_A, 2)), USER_ID))
                .assertNext(result -> {
                    assertThat(result.created()).isFalse();
                    assertThat(result.reservation().reservationId()).isEqualTo(RESERVATION_ID);
                    assertThat(result.reservation().status()).isEqualTo(ReservationStatus.RELEASED);
                })
                .verifyComplete();

        verify(transaction, never()).findItems(any());
    }

    @Test
    void commitOfUnknownReservationIsNotFound() {
        when(reservations.findByReservationId(RESERVATION_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.commit(RESERVATION_ID, USER_ID))
                .expectError(ReservationNotFoundException.class)
                .verify();
    }

    @Test
    void commitIsIdempotentForCommittedReservations() {
        StockReservation committed = reservation(ReservationStatus.COMMITTED, new ReservationItem(PRODUCT_A, 2));
        locate(committed);

        StepVerifier.create(service.commit(RESERVATION_ID, USER_ID))
                .assertNext(dto -> assertThat(dto.status()).isEqualTo(ReservationStatus.COMMITTED))
                .verifyComplete();

        verify(transaction, never()).saveReservation(any());
    }

    @Test
    void commitOfReleasedReservationIsNotActive() {
        locate(reservation(ReservationStatus.EXPIRED, new ReservationItem(PRODUCT_A, 2)));

        StepVerifier.create(service.commit(RESERVATION_ID, USER_ID))
                .expectError(ReservationNotActiveException.class)
                .verify();
    }

    @Test
    void commitConsumesReservedStockAndAlertsWhenStockTurnsLow() {
        StockReservation active = reservation(ReservationStatus.RESERVED, new ReservationItem(PRODUCT_A, 2));
        locate(active);
        when(transaction.findItems(List.of(PRODUCT_A)))
                .thenReturn(Mono.just(Map.of(PRODUCT_A, item(PRODUCT_A, 3, 2, 5, false))));
        when(notificationClient.send(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.commit(RESERVATION_ID, USER_ID))
                .assertNext(dto -> assertThat(dto.status()).isEqualTo(ReservationStatus.COMMITTED))
                .verifyComplete();

        ArgumentCaptor<InventoryItem> saved = ArgumentCaptor.forClass(InventoryItem.class);
        verify(transaction).saveItem(saved.capture());
        assertThat(saved.getValue().reservedQuantity()).isZero();
        assertThat(saved.getValue().availableQuantity()).isEqualTo(3);
        assertThat(saved.getValue().lowStockNotified()).isTrue();
        ArgumentCaptor<NotificationRequestDto> notification = ArgumentCaptor.forClass(NotificationRequestDto.class);
        verify(notificationClient).send(notification.capture());
        assertThat(notification.getValue().type()).isEqualTo("LOW_STOCK");
        assertThat(notification.getValue().recipientId()).isEqualTo(Fixtures.VENDOR_ID);
        assertThat(notification.getValue().referenceId()).isEqualTo(PRODUCT_A);
    }

    @Test
    void commitWithMissingReservedStockFailsTheInvariant() {
        locate(reservation(ReservationStatus.RESERVED, new ReservationItem(PRODUCT_A, 2)));
        when(transaction.findItems(List.of(PRODUCT_A)))
                .thenReturn(Mono.just(Map.of(PRODUCT_A, item(PRODUCT_A, 3, 1, 5, false))));

        StepVerifier.create(service.commit(RESERVATION_ID, USER_ID))
                .expectError(IllegalStateException.class)
                .verify();
    }

    @Test
    void releaseOfCommittedReservationIsNotActiveAndChangesNothing() {
        locate(reservation(ReservationStatus.COMMITTED, new ReservationItem(PRODUCT_A, 2)));

        StepVerifier.create(service.release(RESERVATION_ID, USER_ID))
                .expectError(ReservationNotActiveException.class)
                .verify();

        verify(transaction, never()).saveItem(any());
    }

    @Test
    void releaseRestoresStockAndResetsTheLowStockFlag() {
        locate(reservation(ReservationStatus.RESERVED, new ReservationItem(PRODUCT_A, 4)));
        when(transaction.findItems(List.of(PRODUCT_A)))
                .thenReturn(Mono.just(Map.of(PRODUCT_A, item(PRODUCT_A, 3, 4, 5, true))));

        StepVerifier.create(service.release(RESERVATION_ID, USER_ID))
                .assertNext(dto -> assertThat(dto.status()).isEqualTo(ReservationStatus.RELEASED))
                .verifyComplete();

        ArgumentCaptor<InventoryItem> saved = ArgumentCaptor.forClass(InventoryItem.class);
        verify(transaction).saveItem(saved.capture());
        assertThat(saved.getValue())
                .extracting(InventoryItem::availableQuantity, InventoryItem::reservedQuantity,
                        InventoryItem::lowStockNotified)
                .containsExactly(7, 0, false);
        verify(notificationClient, never()).send(any());
    }

    @Test
    void releaseIsIdempotentForExpiredReservations() {
        locate(reservation(ReservationStatus.EXPIRED, new ReservationItem(PRODUCT_A, 4)));

        StepVerifier.create(service.release(RESERVATION_ID, USER_ID))
                .assertNext(dto -> assertThat(dto.status()).isEqualTo(ReservationStatus.EXPIRED))
                .verifyComplete();

        verify(transaction, never()).saveReservation(any());
    }

    @Test
    void expireSkipsReservationsThatAreNoLongerActive() {
        TransactionStubs.runInside(runner, transaction);
        StockReservation committed = reservation(ReservationStatus.COMMITTED, new ReservationItem(PRODUCT_A, 1));
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.just(committed));

        StepVerifier.create(service.expire(committed)).expectNext(false).verifyComplete();

        verify(transaction, never()).saveReservation(any());
    }

    @Test
    void expireReleasesActiveReservationsAsExpired() {
        TransactionStubs.runInside(runner, transaction);
        StockReservation active = reservation(ReservationStatus.RESERVED, new ReservationItem(PRODUCT_A, 1));
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.just(active));
        when(transaction.findItems(List.of(PRODUCT_A)))
                .thenReturn(Mono.just(Map.of(PRODUCT_A, item(PRODUCT_A, 0, 1, 5, false))));

        StepVerifier.create(service.expire(active)).expectNext(true).verifyComplete();

        ArgumentCaptor<StockReservation> saved = ArgumentCaptor.forClass(StockReservation.class);
        verify(transaction).saveReservation(saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(saved.getValue().releasedAt()).isEqualTo(NOW);
        ArgumentCaptor<StockMovement> movement = ArgumentCaptor.forClass(StockMovement.class);
        verify(transaction).createMovement(movement.capture());
        assertThat(movement.getValue().note()).isEqualTo(ReservationService.EXPIRED_NOTE);
        assertThat(movement.getValue().performedBy()).isEqualTo(ReservationService.EXPIRY_PERFORMER);
    }

    private void locate(StockReservation reservation) {
        TransactionStubs.runInside(runner, transaction);
        when(reservations.findByReservationId(RESERVATION_ID)).thenReturn(Mono.just(reservation));
        when(transaction.findReservation(ORDER_ID)).thenReturn(Mono.just(reservation));
    }

    private static CreateReservationRequest request(StockItemRequest... lines) {
        return new CreateReservationRequest(ORDER_ID, List.of(lines), null);
    }

    private static StockItemRequest line(String productId, int quantity) {
        return new StockItemRequest(productId, quantity);
    }
}
