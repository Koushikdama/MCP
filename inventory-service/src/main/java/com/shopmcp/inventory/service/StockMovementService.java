package com.shopmcp.inventory.service;

import com.shopmcp.inventory.dto.request.MovementFilter;
import com.shopmcp.inventory.dto.response.PageResponse;
import com.shopmcp.inventory.dto.response.StockMovementResponse;
import com.shopmcp.inventory.exception.InventoryNotFoundException;
import com.shopmcp.inventory.mapper.StockMovementMapper;
import com.shopmcp.inventory.repository.InventoryItemRepository;
import com.shopmcp.inventory.repository.StockMovementRepository;
import com.shopmcp.inventory.web.PageQuery;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class StockMovementService {

    private final InventoryItemRepository inventoryItems;
    private final StockMovementRepository movements;

    public StockMovementService(InventoryItemRepository inventoryItems, StockMovementRepository movements) {
        this.inventoryItems = inventoryItems;
        this.movements = movements;
    }

    public Mono<PageResponse<StockMovementResponse>> find(InventoryScope scope, String productId,
                                                          MovementFilter filter, PageQuery page) {
        return inventoryItems.findByProductId(productId)
                .filter(scope::covers)
                .switchIfEmpty(Mono.error(() -> new InventoryNotFoundException(productId)))
                .flatMap(item -> page(productId, scope.vendorId(), filter, page));
    }

    private Mono<PageResponse<StockMovementResponse>> page(String productId, String vendorId, MovementFilter filter,
                                                           PageQuery page) {
        return Mono.zip(movements.find(productId, vendorId, filter, page)
                                .map(StockMovementMapper::toResponse)
                                .collectList(),
                        movements.count(productId, vendorId, filter))
                .map(result -> PageResponse.of(result.getT1(), page, result.getT2()));
    }
}
