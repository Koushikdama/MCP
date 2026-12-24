package com.shopmcp.inventory.service;

import com.shopmcp.inventory.config.InventoryProperties;
import com.shopmcp.inventory.dto.request.CreateReservationRequest;
import com.shopmcp.inventory.dto.response.ReservationDto;
import com.shopmcp.inventory.dto.response.UnavailableItemDto;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.MovementReference;
import com.shopmcp.inventory.entity.ReservationItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.exception.InsufficientStockException;
import com.shopmcp.inventory.exception.ReservationNotActiveException;
import com.shopmcp.inventory.exception.ReservationNotFoundException;
import com.shopmcp.inventory.mapper.ReservationMapper;
import com.shopmcp.inventory.repository.DocumentAlreadyExistsException;
import com.shopmcp.inventory.repository.StockReservationRepository;
import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import com.shopmcp.inventory.util.Ids;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class ReservationService {

    public static final String EXPIRY_PERFORMER = "system:reservation-expiry-job";
    static final String EXPIRED_NOTE = "Reservation expired";
    static final String FAILURE_METRIC = "stock.reservation.failures";
    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);

    private final StockTransactionRunner transactions;
    private final StockReservationRepository reservations;
    private final LowStockService lowStockService;
    private final BackInStockService backInStockService;
    private final InventoryProperties properties;
    private final Clock clock;
    private final Counter reservationFailures;

    public ReservationService(StockTransactionRunner transactions, StockReservationRepository reservations,
                              LowStockService lowStockService, BackInStockService backInStockService,
                              InventoryProperties properties, Clock clock, MeterRegistry meterRegistry) {
        this.transactions = transactions;
        this.reservations = reservations;
        this.lowStockService = lowStockService;
        this.backInStockService = backInStockService;
        this.properties = properties;
        this.clock = clock;
        this.reservationFailures = Counter.builder(FAILURE_METRIC).register(meterRegistry);
    }

    public Mono<ReservationResult> reserve(CreateReservationRequest request, String performedBy) {
        String orderId = request.orderId();
        List<ReservationItem> lines = request.items().stream()
                .map(item -> new ReservationItem(item.productId(), item.quantity()))
                .sorted(Comparator.comparing(ReservationItem::productId))
                .toList();
        Duration ttl = Duration.ofMinutes(request.ttlMinutes() == null
                ? properties.reservation().defaultTtlMinutes()
                : request.ttlMinutes());
        return transactions.run(transaction -> transaction.findReservation(orderId)
                        .map(existing -> replay(existing, lines))
                        .switchIfEmpty(Mono.defer(() -> transaction.findItems(productIds(lines))
                                .map(items -> hold(transaction, orderId, lines, items, ttl, performedBy)))))
                .onErrorResume(DocumentAlreadyExistsException.class, error -> reservations.findByOrderId(orderId)
                        .map(existing -> replay(existing, lines))
                        .switchIfEmpty(Mono.error(error)))
                .doOnError(InsufficientStockException.class, error -> recordFailure(orderId, error));
    }

    public Mono<ReservationDto> commit(String reservationId, String performedBy) {
        return locate(reservationId)
                .flatMap(located -> transactions.run(transaction -> current(transaction, located)
                        .flatMap(reservation -> switch (reservation.status()) {
                            case COMMITTED -> Mono.just(TransactionOutcome.withoutAlerts(reservation));
                            case RELEASED, EXPIRED -> Mono.error(new ReservationNotActiveException(
                                    "Reservation " + reservationId + " is " + reservation.status() + "."));
                            case RESERVED -> transaction.findItems(reservation.productIds())
                                    .map(items -> commitStock(transaction, reservation, items, performedBy));
                        })))
                .flatMap(outcome -> lowStockService.notifyVendors(outcome.lowStockAlerts())
                        .thenReturn(ReservationMapper.toDto(outcome.value())));
    }

    public Mono<ReservationDto> release(String reservationId, String performedBy) {
        return locate(reservationId)
                .flatMap(located -> transactions.run(transaction -> current(transaction, located)
                        .flatMap(reservation -> switch (reservation.status()) {
                            case RELEASED, EXPIRED -> Mono.just(TransactionOutcome.withoutAlerts(reservation));
                            case COMMITTED -> Mono.error(new ReservationNotActiveException("Reservation "
                                    + reservationId + " is COMMITTED; committed stock is returned via returns."));
                            case RESERVED -> transaction.findItems(reservation.productIds())
                                    .map(items -> releaseStock(transaction, reservation, items,
                                            ReservationStatus.RELEASED, null, performedBy));
                        })))
                .flatMap(outcome -> backInStockService.announce(outcome.backInStock())
                        .thenReturn(ReservationMapper.toDto(outcome.value())));
    }

    public Mono<Boolean> expire(StockReservation candidate) {
        return transactions.run(transaction -> transaction.findReservation(candidate.orderId())
                        .filter(StockReservation::isActive)
                        .flatMap(reservation -> transaction.findItems(reservation.productIds())
                                .map(items -> releaseStock(transaction, reservation, items,
                                        ReservationStatus.EXPIRED, EXPIRED_NOTE, EXPIRY_PERFORMER))))
                .flatMap(outcome -> backInStockService.announce(outcome.backInStock()).thenReturn(true))
                .defaultIfEmpty(false);
    }

    public Flux<StockReservation> findExpirable(Instant cutoff, int limit) {
        return reservations.findExpirable(cutoff, limit);
    }

    private ReservationResult hold(StockTransaction transaction, String orderId, List<ReservationItem> lines,
                                   Map<String, InventoryItem> items, Duration ttl, String performedBy) {
        List<UnavailableItemDto> unavailable = lines.stream()
                .filter(line -> availableOf(items, line) < line.quantity())
                .map(line -> new UnavailableItemDto(line.productId(), line.quantity(), availableOf(items, line)))
                .toList();
        if (!unavailable.isEmpty()) {
            throw new InsufficientStockException(unavailable);
        }
        Instant now = clock.instant();
        String reservationId = Ids.newId();
        MovementReference reference = MovementReference.reservation(reservationId);
        for (ReservationItem line : lines) {
            InventoryItem item = items.get(line.productId());
            InventoryItem changed = item.withQuantities(item.availableQuantity() - line.quantity(),
                    item.reservedQuantity() + line.quantity(), now);
            transaction.saveItem(changed);
            transaction.createMovement(StockMovement.of(changed, StockMovementType.RESERVE, -line.quantity(),
                    line.quantity(), reference, null, performedBy));
        }
        StockReservation reservation = StockReservation.newReservation(reservationId, orderId, lines, now,
                now.plus(ttl));
        transaction.createReservation(reservation);
        return new ReservationResult(ReservationMapper.toDto(reservation), true);
    }

    private TransactionOutcome<StockReservation> commitStock(StockTransaction transaction,
                                                             StockReservation reservation,
                                                             Map<String, InventoryItem> items, String performedBy) {
        Instant now = clock.instant();
        MovementReference reference = MovementReference.reservation(reservation.reservationId());
        List<InventoryItem> alerts = new ArrayList<>();
        for (ReservationItem line : reservation.items()) {
            InventoryItem item = heldItem(items, reservation, line);
            InventoryItem changed = item.withQuantities(item.availableQuantity(),
                    item.reservedQuantity() - line.quantity(), now);
            LowStockEvaluation evaluation = lowStockService.evaluate(changed);
            transaction.saveItem(evaluation.item());
            transaction.createMovement(StockMovement.of(changed, StockMovementType.COMMIT, 0, -line.quantity(),
                    reference, null, performedBy));
            if (evaluation.alertDue()) {
                alerts.add(evaluation.item());
            }
        }
        StockReservation committed = reservation.committed(now);
        transaction.saveReservation(committed);
        return TransactionOutcome.withLowStock(committed, alerts);
    }

    private TransactionOutcome<StockReservation> releaseStock(StockTransaction transaction,
                                                              StockReservation reservation,
                                                              Map<String, InventoryItem> items,
                                                              ReservationStatus finalStatus, String note,
                                                              String performedBy) {
        Instant now = clock.instant();
        MovementReference reference = MovementReference.reservation(reservation.reservationId());
        List<String> backInStock = new ArrayList<>();
        for (ReservationItem line : reservation.items()) {
            InventoryItem item = heldItem(items, reservation, line);
            InventoryItem changed = item.withQuantities(item.availableQuantity() + line.quantity(),
                    item.reservedQuantity() - line.quantity(), now);
            transaction.saveItem(lowStockService.resetIfRecovered(changed));
            transaction.createMovement(StockMovement.of(changed, StockMovementType.RELEASE, line.quantity(),
                    -line.quantity(), reference, note, performedBy));
            if (BackInStockService.isBackInStock(item, changed)) {
                backInStock.add(changed.productId());
            }
        }
        StockReservation released = reservation.released(finalStatus, now);
        transaction.saveReservation(released);
        return TransactionOutcome.withBackInStock(released, backInStock);
    }

    private Mono<StockReservation> locate(String reservationId) {
        return reservations.findByReservationId(reservationId)
                .switchIfEmpty(Mono.error(() -> new ReservationNotFoundException("reservation " + reservationId)));
    }

    private Mono<StockReservation> current(StockTransaction transaction, StockReservation located) {
        return transaction.findReservation(located.orderId())
                .switchIfEmpty(Mono.error(() -> new ReservationNotFoundException(
                        "reservation " + located.reservationId())));
    }

    private ReservationResult replay(StockReservation existing, List<ReservationItem> requested) {
        if (!existing.items().equals(requested)) {
            log.atWarn().setMessage("Reservation replay with different items")
                    .addKeyValue("orderId", existing.orderId())
                    .addKeyValue("storedItems", existing.items())
                    .addKeyValue("requestedItems", requested)
                    .log();
        }
        return new ReservationResult(ReservationMapper.toDto(existing), false);
    }

    private void recordFailure(String orderId, InsufficientStockException error) {
        reservationFailures.increment();
        log.atInfo().setMessage("Reservation rejected for insufficient stock")
                .addKeyValue("orderId", orderId)
                .addKeyValue("unavailableItems", error.getUnavailableItems())
                .log();
    }

    private static InventoryItem heldItem(Map<String, InventoryItem> items, StockReservation reservation,
                                          ReservationItem line) {
        InventoryItem item = items.get(line.productId());
        if (item == null || item.reservedQuantity() < line.quantity()) {
            log.atError().setMessage("Reserved stock invariant broken")
                    .addKeyValue("reservationId", reservation.reservationId())
                    .addKeyValue("productId", line.productId())
                    .log();
            throw new IllegalStateException("Reserved stock is missing for product " + line.productId()
                    + " in reservation " + reservation.reservationId());
        }
        return item;
    }

    private static int availableOf(Map<String, InventoryItem> items, ReservationItem line) {
        InventoryItem item = items.get(line.productId());
        return item == null ? 0 : item.availableQuantity();
    }

    private static List<String> productIds(List<ReservationItem> lines) {
        return lines.stream().map(ReservationItem::productId).toList();
    }
}
