package com.shopmcp.inventory.service;

import com.shopmcp.inventory.config.InventoryProperties;
import com.shopmcp.inventory.dto.request.AdjustStockRequest;
import com.shopmcp.inventory.dto.request.CreateInventoryRequest;
import com.shopmcp.inventory.dto.request.RestockRequest;
import com.shopmcp.inventory.dto.request.UpdateThresholdRequest;
import com.shopmcp.inventory.dto.response.AvailabilityDto;
import com.shopmcp.inventory.dto.response.InventoryDto;
import com.shopmcp.inventory.dto.response.InventoryResponse;
import com.shopmcp.inventory.dto.response.PageResponse;
import com.shopmcp.inventory.dto.response.StockCountsResponse;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.MovementReference;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.exception.InvalidStockAdjustmentException;
import com.shopmcp.inventory.exception.InventoryAlreadyExistsException;
import com.shopmcp.inventory.exception.InventoryNotFoundException;
import com.shopmcp.inventory.mapper.InventoryMapper;
import com.shopmcp.inventory.repository.DocumentAlreadyExistsException;
import com.shopmcp.inventory.repository.InventoryFilter;
import com.shopmcp.inventory.repository.InventoryItemRepository;
import com.shopmcp.inventory.repository.StockTransaction;
import com.shopmcp.inventory.repository.StockTransactionRunner;
import com.shopmcp.inventory.web.PageQuery;
import com.shopmcp.inventory.web.SortQuery;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class InventoryService {

    private final StockTransactionRunner transactions;
    private final InventoryItemRepository inventoryItems;
    private final LowStockService lowStockService;
    private final BackInStockService backInStockService;
    private final InventoryProperties properties;
    private final Clock clock;

    public InventoryService(StockTransactionRunner transactions, InventoryItemRepository inventoryItems,
                            LowStockService lowStockService, BackInStockService backInStockService,
                            InventoryProperties properties, Clock clock) {
        this.transactions = transactions;
        this.inventoryItems = inventoryItems;
        this.lowStockService = lowStockService;
        this.backInStockService = backInStockService;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<InventoryDto> create(CreateInventoryRequest request, String performedBy) {
        String productId = request.productId();
        return transactions.run(transaction -> transaction.findItem(productId)
                        .flatMap(existing -> Mono.<InventoryItem>error(new InventoryAlreadyExistsException(productId)))
                        .switchIfEmpty(Mono.fromCallable(() -> insert(transaction, request, performedBy))))
                .onErrorMap(DocumentAlreadyExistsException.class,
                        error -> new InventoryAlreadyExistsException(productId))
                .map(InventoryMapper::toDto);
    }

    public Mono<StockCountsResponse> counts(String vendorId) {
        return Mono.zip(inventoryItems.count(new InventoryFilter(vendorId, false)),
                        inventoryItems.count(new InventoryFilter(vendorId, true)),
                        inventoryItems.countOutOfStock(vendorId))
                .map(counts -> new StockCountsResponse(counts.getT1(), counts.getT2(), counts.getT3()));
    }

    public Flux<AvailabilityDto> availability(List<String> productIds) {
        return inventoryItems.findByProductIds(productIds.stream().distinct().toList())
                .map(InventoryMapper::toAvailability);
    }

    public Mono<PageResponse<InventoryResponse>> list(InventoryScope scope, String vendorId, boolean lowStockOnly,
                                                      SortQuery sort, PageQuery page) {
        InventoryFilter filter = new InventoryFilter(scope.vendorFilter(vendorId), lowStockOnly);
        return Mono.zip(inventoryItems.find(filter, sort, page).map(InventoryMapper::toResponse).collectList(),
                        inventoryItems.count(filter))
                .map(result -> PageResponse.of(result.getT1(), page, result.getT2()));
    }

    public Mono<InventoryResponse> get(InventoryScope scope, String productId) {
        return inventoryItems.findByProductId(productId)
                .filter(scope::covers)
                .switchIfEmpty(Mono.error(() -> new InventoryNotFoundException(productId)))
                .map(InventoryMapper::toResponse);
    }

    public Mono<InventoryResponse> restock(String vendorId, String productId, RestockRequest request, String userId) {
        return transactions.run(transaction -> ownedItem(transaction, vendorId, productId)
                        .map(item -> {
                            int available = item.availableQuantity() + request.quantity();
                            if (available > properties.maxStockPerProduct()) {
                                throw new InvalidStockAdjustmentException("Restocking " + request.quantity()
                                        + " unit(s) would exceed " + properties.maxStockPerProduct() + " units.");
                            }
                            InventoryItem changed = item.withQuantities(available, item.reservedQuantity(),
                                    clock.instant());
                            transaction.createMovement(StockMovement.of(changed, StockMovementType.RESTOCK,
                                    request.quantity(), 0, MovementReference.manual(), request.note(), userId));
                            return saveEvaluated(transaction, item, changed);
                        }))
                .flatMap(this::respond);
    }

    public Mono<InventoryResponse> adjust(String vendorId, String productId, AdjustStockRequest request,
                                          String userId) {
        return transactions.run(transaction -> ownedItem(transaction, vendorId, productId)
                        .map(item -> {
                            int target = request.availableQuantity();
                            if (target == item.availableQuantity()) {
                                throw new InvalidStockAdjustmentException(
                                        "Available quantity is already " + target + "; nothing to adjust.");
                            }
                            InventoryItem changed = item.withQuantities(target, item.reservedQuantity(),
                                    clock.instant());
                            transaction.createMovement(StockMovement.of(changed, StockMovementType.ADJUSTMENT,
                                    target - item.availableQuantity(), 0, MovementReference.manual(),
                                    request.reason(), userId));
                            return saveEvaluated(transaction, item, changed);
                        }))
                .flatMap(this::respond);
    }

    public Mono<InventoryResponse> updateThreshold(String vendorId, String productId,
                                                   UpdateThresholdRequest request) {
        return transactions.run(transaction -> ownedItem(transaction, vendorId, productId)
                        .map(item -> saveEvaluated(transaction, item,
                                item.withLowStockThreshold(request.lowStockThreshold(), clock.instant()))))
                .flatMap(this::respond);
    }

    private InventoryItem insert(StockTransaction transaction, CreateInventoryRequest request, String performedBy) {
        int threshold = request.lowStockThreshold() == null
                ? properties.defaultLowStockThreshold()
                : request.lowStockThreshold();
        InventoryItem item = InventoryItem.newItem(request.productId(), request.vendorId(),
                request.initialQuantity(), threshold, clock.instant());
        transaction.createItem(item);
        transaction.createMovement(StockMovement.of(item, StockMovementType.INITIAL, item.availableQuantity(), 0,
                MovementReference.product(item.productId()), null, performedBy));
        return item;
    }

    private Mono<InventoryItem> ownedItem(StockTransaction transaction, String vendorId, String productId) {
        return transaction.findItem(productId)
                .filter(item -> item.belongsTo(vendorId))
                .switchIfEmpty(Mono.error(() -> new InventoryNotFoundException(productId)));
    }

    private TransactionOutcome<InventoryItem> saveEvaluated(StockTransaction transaction, InventoryItem before,
                                                            InventoryItem changed) {
        LowStockEvaluation evaluation = lowStockService.evaluate(changed);
        transaction.saveItem(evaluation.item());
        List<InventoryItem> alerts = evaluation.alertDue() ? List.of(evaluation.item()) : List.of();
        List<String> backInStock = BackInStockService.isBackInStock(before, changed)
                ? List.of(changed.productId())
                : List.of();
        return new TransactionOutcome<>(evaluation.item(), alerts, backInStock);
    }

    private Mono<InventoryResponse> respond(TransactionOutcome<InventoryItem> outcome) {
        return lowStockService.notifyVendors(outcome.lowStockAlerts())
                .then(backInStockService.announce(outcome.backInStock()))
                .thenReturn(InventoryMapper.toResponse(outcome.value()));
    }
}
