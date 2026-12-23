package com.shopmcp.inventory.controller;

import com.shopmcp.inventory.dto.request.AvailabilityRequest;
import com.shopmcp.inventory.dto.request.CreateInventoryRequest;
import com.shopmcp.inventory.dto.request.StockReturnRequest;
import com.shopmcp.inventory.dto.response.AvailabilityDto;
import com.shopmcp.inventory.dto.response.InventoryDto;
import com.shopmcp.inventory.dto.response.StockReturnResponse;
import com.shopmcp.inventory.security.InternalHeaders;
import com.shopmcp.inventory.service.InventoryService;
import com.shopmcp.inventory.service.StockReturnService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/inventory")
@Tag(name = "internal")
public class InternalInventoryController {

    private final InventoryService inventoryService;
    private final StockReturnService stockReturnService;

    public InternalInventoryController(InventoryService inventoryService, StockReturnService stockReturnService) {
        this.inventoryService = inventoryService;
        this.stockReturnService = stockReturnService;
    }

    @PostMapping
    @Operation(summary = "Create the inventory record of a new product")
    public Mono<ResponseEntity<InventoryDto>> create(
            @Valid @RequestBody CreateInventoryRequest request,
            @RequestHeader(name = InternalHeaders.USER_ID, required = false) String userId) {
        return inventoryService.create(request, userId)
                .map(inventory -> ResponseEntity.status(HttpStatus.CREATED).body(inventory));
    }

    @PostMapping("/availability")
    @Operation(summary = "Batch availability lookup")
    public Flux<AvailabilityDto> availability(@Valid @RequestBody AvailabilityRequest request) {
        return inventoryService.availability(request.productIds());
    }

    @PostMapping("/returns")
    @Operation(summary = "Return stock of a cancelled confirmed order")
    public Mono<StockReturnResponse> returns(
            @Valid @RequestBody StockReturnRequest request,
            @RequestHeader(name = InternalHeaders.USER_ID, required = false) String userId) {
        return stockReturnService.returnStock(request, userId);
    }
}
