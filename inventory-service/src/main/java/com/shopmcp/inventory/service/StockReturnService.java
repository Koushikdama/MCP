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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class StockReturnService {

    private static final String ITEMS_FIELD = "items";

    private final StockTransactionRunner transactions;
    private final LowStockService lowStockService;
    private final BackInStockService backInStockService;
    private final Clock clock;

    public StockReturnService(StockTransactionRunner transactions, LowStockService lowStockService,
                              BackInStockService backInStockService, Clock clock) {
        this.transactions = transactions;
        this.lowStockService = lowStockService;
        this.backInStockService = backInStockService;
        this.clock = clock;
    }

    public Mono<StockReturnResponse> returnStock(StockReturnRequest request, String performedBy) {
        String orderId = request.orderId();
        String key = request.returnId() == null ? orderId : request.returnId();
        List<ReservationItem> lines = request.items().stream()
                .map(item -> new ReservationItem(item.productId(), item.quantity()))
                .sorted(Comparator.comparing(ReservationItem::productId))
                .toList();
        return transactions.run(transaction -> transaction.findReservation(orderId)
                        .switchIfEmpty(Mono.error(() -> new ReservationNotFoundException("order " + orderId)))
                        .flatMap(reservation -> committed(reservation, request.items()))
                        .flatMap(reservation -> transaction.findExistingMovementIds(movementIds(orderId, key, lines))
                                .flatMap(existing -> {
                                    List<ReservationItem> pending = lines.stream()
                                            .filter(line -> !existing.contains(movementId(key, line)))
                                            .toList();
                                    requireRemaining(reservation, request.items(), pending, existing);
                                    return transaction.findItems(pending.stream().map(ReservationItem::productId)
                                                    .toList())
                                            .map(items -> applyReturns(transaction, reservation, key, pending, items,
                                                    performedBy));
                                })))
                .flatMap(outcome -> backInStockService.announce(outcome.backInStock()).thenReturn(outcome.value()))
                .map(reservation -> new StockReturnResponse(orderId, lines.size()));
    }

    private Mono<StockReservation> committed(StockReservation reservation, List<StockItemRequest> requested) {
        if (reservation.status() != ReservationStatus.COMMITTED) {
            return Mono.error(new ReservationNotActiveException("Reservation for order " + reservation.orderId()
                    + " is " + reservation.status() + "; only COMMITTED reservations accept returns."));
        }
        rejectInvalid(requested, line -> violation(reservation, line));
        return Mono.just(reservation);
    }

    private static Optional<InvalidLine> violation(StockReservation reservation, StockItemRequest line) {
        Optional<ReservationItem> reserved = reservation.item(line.productId());
        if (reserved.isEmpty()) {
            return Optional.of(new InvalidLine("product is not part of the reservation", line.productId()));
        }
        return line.quantity() > reserved.get().quantity()
                ? Optional.of(new InvalidLine("must not exceed the reserved quantity " + reserved.get().quantity(),
                        line.quantity()))
                : Optional.empty();
    }

    private static void requireRemaining(StockReservation reservation, List<StockItemRequest> requested,
                                         List<ReservationItem> pending, Set<String> existingMovements) {
        Set<String> pendingIds = pending.stream().map(ReservationItem::productId)
                .collect(Collectors.toUnmodifiableSet());
        rejectInvalid(requested, line -> {
            if (!pendingIds.contains(line.productId())) {
                return Optional.empty();
            }
            int remaining = remaining(reservation, line.productId(), existingMovements);
            return line.quantity() > remaining
                    ? Optional.of(new InvalidLine("must not exceed the quantity not yet returned " + remaining,
                            line.quantity()))
                    : Optional.empty();
        });
    }

    private static int remaining(StockReservation reservation, String productId, Set<String> existingMovements) {
        int reserved = reservation.item(productId).map(ReservationItem::quantity).orElse(0);
        boolean returnedBeforeTracking = !reservation.returnedQuantities().containsKey(productId)
                && existingMovements.contains(movementId(reservation.orderId(), productId));
        return returnedBeforeTracking ? 0 : reserved - reservation.returnedQuantity(productId);
    }

    private static void rejectInvalid(List<StockItemRequest> requested,
                                      Function<StockItemRequest, Optional<InvalidLine>> check) {
        List<FieldViolation> violations = IntStream.range(0, requested.size())
                .mapToObj(index -> check.apply(requested.get(index))
                        .map(invalid -> new FieldViolation(ITEMS_FIELD + "[" + index + "]", invalid.message(),
                                invalid.rejectedValue())))
                .flatMap(Optional::stream)
                .toList();
        if (!violations.isEmpty()) {
            throw new ValidationException("One or more return lines are invalid.", violations);
        }
    }

    private TransactionOutcome<StockReservation> applyReturns(StockTransaction transaction,
                                                              StockReservation reservation, String key,
                                                              List<ReservationItem> pending,
                                                              Map<String, InventoryItem> items,
                                                              String performedBy) {
        if (pending.isEmpty()) {
            return TransactionOutcome.withoutAlerts(reservation);
        }
        Instant now = clock.instant();
        MovementReference reference = MovementReference.orderReturn(reservation.orderId(), key);
        List<String> backInStock = new ArrayList<>();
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
            if (BackInStockService.isBackInStock(item, changed)) {
                backInStock.add(changed.productId());
            }
        }
        StockReservation returned = reservation.withReturned(pending, now);
        transaction.saveReservation(returned);
        return TransactionOutcome.withBackInStock(returned, backInStock);
    }

    private static List<String> movementIds(String orderId, String key, List<ReservationItem> lines) {
        return lines.stream()
                .flatMap(line -> Stream.of(movementId(key, line), movementId(orderId, line)))
                .distinct()
                .toList();
    }

    private static String movementId(String key, ReservationItem line) {
        return movementId(key, line.productId());
    }

    private static String movementId(String key, String productId) {
        return StockMovement.keyOf(key, productId, StockMovementType.RETURN);
    }

    private record InvalidLine(String message, Object rejectedValue) {
    }
}
