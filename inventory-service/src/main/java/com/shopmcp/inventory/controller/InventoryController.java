package com.shopmcp.inventory.controller;

import com.shopmcp.inventory.config.OpenApiConfig;
import com.shopmcp.inventory.dto.request.AdjustStockRequest;
import com.shopmcp.inventory.dto.request.MovementFilter;
import com.shopmcp.inventory.dto.request.RestockRequest;
import com.shopmcp.inventory.dto.request.UpdateThresholdRequest;
import com.shopmcp.inventory.dto.response.InventoryResponse;
import com.shopmcp.inventory.dto.response.PageResponse;
import com.shopmcp.inventory.dto.response.StockMovementResponse;
import com.shopmcp.inventory.service.InventoryAccessService;
import com.shopmcp.inventory.service.InventoryService;
import com.shopmcp.inventory.service.StockMovementService;
import com.shopmcp.inventory.validation.InventorySort;
import com.shopmcp.inventory.validation.MovementSort;
import com.shopmcp.inventory.validation.RequestIds;
import com.shopmcp.inventory.web.PageQuery;
import com.shopmcp.inventory.web.SortQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.hibernate.validator.constraints.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/inventory")
@Tag(name = "inventory")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class InventoryController {

    private static final String PRODUCT_ID = "productId";
    private static final String READ_RULE = "Gateway rule inventory-read: inventory:read sees every store, "
            + "store:manage sees only the caller's own store.";
    private static final String WRITE_RULE = "Gateway rule inventory-write: store:manage, own store only. "
            + "A product of another store is reported as not found.";

    private final InventoryAccessService accessService;
    private final InventoryService inventoryService;
    private final StockMovementService stockMovementService;

    public InventoryController(InventoryAccessService accessService, InventoryService inventoryService,
                               StockMovementService stockMovementService) {
        this.accessService = accessService;
        this.inventoryService = inventoryService;
        this.stockMovementService = stockMovementService;
    }

    @GetMapping
    @Operation(summary = "List inventory",
            description = READ_RULE + " The vendorId filter applies only to inventory:read callers.")
    public Mono<PageResponse<InventoryResponse>> list(
            @RequestParam(defaultValue = "false") boolean lowStockOnly,
            @RequestParam(required = false) @UUID String vendorId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        return Mono.defer(() -> {
            PageQuery pageQuery = PageQuery.of(page, size);
            SortQuery sortQuery = InventorySort.parse(sort);
            return accessService.readScope()
                    .flatMap(scope -> inventoryService.list(scope, vendorId, lowStockOnly, sortQuery, pageQuery));
        });
    }

    @GetMapping("/{productId}")
    @Operation(summary = "Get the stock of one product", description = READ_RULE)
    public Mono<InventoryResponse> get(@PathVariable @UUID String productId) {
        return accessService.readScope().flatMap(scope -> inventoryService.get(scope, productId));
    }

    @GetMapping("/{productId}/movements")
    @Operation(summary = "Stock movement history of one product", description = READ_RULE)
    public Mono<PageResponse<StockMovementResponse>> movements(
            @PathVariable @UUID String productId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        return Mono.defer(() -> {
            MovementSort.requireFixed(sort);
            MovementFilter filter = MovementFilter.parse(type, from, to);
            PageQuery pageQuery = PageQuery.of(page, size);
            return accessService.readScope()
                    .flatMap(scope -> stockMovementService.find(scope, productId, filter, pageQuery));
        });
    }

    @PostMapping("/{productId}/restock")
    @Operation(summary = "Add units to a product of the caller's store", description = WRITE_RULE)
    public Mono<InventoryResponse> restock(@PathVariable String productId,
                                           @Valid @RequestBody RestockRequest request) {
        return Mono.defer(() -> {
            RequestIds.requireUuid(PRODUCT_ID, productId);
            return accessService.writeScope().flatMap(scope ->
                    inventoryService.restock(scope.vendorId(), productId, request, scope.userId()));
        });
    }

    @PutMapping("/{productId}/adjust")
    @Operation(summary = "Set the available quantity of a product of the caller's store", description = WRITE_RULE)
    public Mono<InventoryResponse> adjust(@PathVariable String productId,
                                          @Valid @RequestBody AdjustStockRequest request) {
        return Mono.defer(() -> {
            RequestIds.requireUuid(PRODUCT_ID, productId);
            return accessService.writeScope().flatMap(scope ->
                    inventoryService.adjust(scope.vendorId(), productId, request, scope.userId()));
        });
    }

    @PatchMapping("/{productId}/threshold")
    @Operation(summary = "Change the low-stock threshold of a product of the caller's store",
            description = WRITE_RULE)
    public Mono<InventoryResponse> updateThreshold(@PathVariable String productId,
                                                   @Valid @RequestBody UpdateThresholdRequest request) {
        return Mono.defer(() -> {
            RequestIds.requireUuid(PRODUCT_ID, productId);
            return accessService.writeScope().flatMap(scope ->
                    inventoryService.updateThreshold(scope.vendorId(), productId, request));
        });
    }
}
