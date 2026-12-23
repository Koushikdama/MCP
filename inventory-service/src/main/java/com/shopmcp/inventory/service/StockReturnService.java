package com.shopmcp.inventory.service;

import com.shopmcp.inventory.dto.request.StockItemRequest;
import com.shopmcp.inventory.dto.request.StockReturnRequest;
import com.shopmcp.inventory.dto.response.StockReturnResponse;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.MovementReference;
import com.shopmcp.inventory.entity.ReservationItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.exception.FieldViolation;
import com.shopmcp.inventory.exception.ReservationNotActiveException;
import com.shopmcp.inventory.exception.ReservationNotFoundException;
import com.shopmcp.inventory.exception.ValidationException;
import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class StockReturnService {

    private static final String ITEMS_FIELD = "items";

    private final StockTransactionRunner transactions;
    private final LowStockService lowStockService;
    private final Clock clock;

    public StockReturnService(StockTransactionRunner transactions, LowStockService lowStockService, Clock clock) {
        this.transactions = transactions;
        this.lowStockService = lowStockService;
        this.clock = clock;
    }

    public Mono<StockReturnResponse> returnStock(StockReturnRequest request, String performedBy) {
        String orderId = request.orderId();
        List<ReservationItem> lines = request.items().stream()
                .map(item -> new ReservationItem(item.productId(), item.quantity()))
                .sorted(Comparator.comparing(ReservationItem::productId))
                .toList();
        return transactions.run(transaction -> transaction.findReservation(orderId)
                .switchIfEmpty(Mono.error(() -> new ReservationNotFoundException("order " + orderId)))
                .flatMap(reservation -> validated(reservation, request.items()))
                .flatMap(reservation -> transaction.findExistingMovementIds(movementIds(orderId, lines)))
                .flatMap(returned -> {
                    List<ReservationItem> pending = lines.stream()
                            .filter(line -> !returned.contains(movementId(orderId, line)))
                            .toList();
                    return transaction.findItems(pending.stream().map(ReservationItem::productId).toList())
                            .doOnNext(items -> applyReturns(transaction, orderId, pending, items, performedBy));
                })
                .thenReturn(new StockReturnResponse(orderId, lines.size())));
    }

    private Mono<StockReservation> validated(StockReservation reservation, List<StockItemRequest> requested) {
        if (reservation.status() != ReservationStatus.COMMITTED) {
            return Mono.error(new ReservationNotActiveException("Reservation for order " + reservation.orderId()
                    + " is " + reservation.status() + "; only COMMITTED reservations accept returns."));
        }
        List<FieldViolation> violations = IntStream.range(0, requested.size())
                .mapToObj(index -> violation(reservation, requested.get(index), index))
                .flatMap(Optional::stream)
                .toList();
        if (!violations.isEmpty()) {
            return Mono.error(new ValidationException("One or more return lines are invalid.", violations));
        }
        return Mono.just(reservation);
    }

    private static Optional<FieldViolation> violation(StockReservation reservation, StockItemRequest line,
                                                      int index) {
        String field = ITEMS_FIELD + "[" + index + "]";
        Optional<ReservationItem> reserved = reservation.item(line.productId());
        if (reserved.isEmpty()) {
            return Optional.of(new FieldViolation(field, "product is not part of the reservation",
                    line.productId()));
        }
        if (line.quantity() > reserved.get().quantity()) {
            return Optional.of(new FieldViolation(field,
                    "must not exceed the reserved quantity " + reserved.get().quantity(), line.quantity()));
        }
        return Optional.empty();
    }

    private void applyReturns(StockTransaction transaction, String orderId, List<ReservationItem> pending,
                              Map<String, InventoryItem> items, String performedBy) {
        Instant now = clock.instant();
        MovementReference reference = MovementReference.order(orderId);
        for (ReservationItem line : pending) {
            InventoryItem item = items.get(line.productId());
            if (item == null) {
                throw new IllegalStateException("Inventory record is missing for returned product "
                        + line.productId());
            }
            InventoryItem changed = item.withQuantities(item.availableQuantity() + line.quantity(),
                    item.reservedQuantity(), now);
            transaction.saveItem(lowStockService.resetIfRecovered(changed));
            transaction.createMovement(StockMovement.of(changed, StockMovementType.RETURN, line.quantity(), 0,
                    reference, null, performedBy));
        }
    }

    private static List<String> movementIds(String orderId, List<ReservationItem> lines) {
        return lines.stream().map(line -> movementId(orderId, line)).toList();
    }

    private static String movementId(String orderId, ReservationItem line) {
        return StockMovement.keyOf(orderId, line.productId(), StockMovementType.RETURN);
    }
}
