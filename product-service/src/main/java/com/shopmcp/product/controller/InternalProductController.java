package com.shopmcp.product.controller;

import com.shopmcp.product.dto.request.ProductBatchRequest;
import com.shopmcp.product.dto.request.UpdateVendorVisibilityRequest;
import com.shopmcp.product.dto.response.ProductCountsResponse;
import com.shopmcp.product.dto.response.ProductSnapshotResponse;
import com.shopmcp.product.dto.response.VisibilityUpdateResponse;
import com.shopmcp.product.service.BackInStockService;
import com.shopmcp.product.service.InternalProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/products")
@Tag(name = "internal")
public class InternalProductController {

    private static final String VENDOR_ID = "vendorId";
    private static final String PRODUCT_ID = "productId";

    private final InternalProductService internalProductService;
    private final BackInStockService backInStockService;

    public InternalProductController(InternalProductService internalProductService,
                                     BackInStockService backInStockService) {
        this.internalProductService = internalProductService;
        this.backInStockService = backInStockService;
    }

    @PostMapping("/batch")
    @Operation(summary = "Product batch snapshot", description = "Snapshots for cart and order, unknown ids omitted.")
    public Flux<ProductSnapshotResponse> batch(@Valid @RequestBody ProductBatchRequest request) {
        return internalProductService.findSnapshots(request);
    }

    @GetMapping("/summary")
    @Operation(summary = "Product counts", description = "Of one vendor, or of the whole shop without vendorId.")
    public Mono<ProductCountsResponse> summary(@RequestParam(required = false) String vendorId) {
        return vendorId == null
                ? internalProductService.counts(null)
                : PathIds.uuid(VENDOR_ID, vendorId).flatMap(internalProductService::counts);
    }

    @PatchMapping("/by-vendor/{vendorId}/visibility")
    @Operation(summary = "Update vendor visibility", description = "Hides or shows all products of a vendor.")
    public Mono<VisibilityUpdateResponse> updateVisibility(@PathVariable String vendorId,
                                                           @Valid @RequestBody UpdateVendorVisibilityRequest request) {
        return PathIds.uuid(VENDOR_ID, vendorId)
                .flatMap(id -> internalProductService.updateVendorVisibility(id, request.vendorActive()));
    }

    @PostMapping("/{productId}/back-in-stock")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Announce a restocked product",
            description = "Notifies customers who saved the product, in the background.")
    public Mono<Void> backInStock(@PathVariable String productId) {
        return PathIds.uuid(PRODUCT_ID, productId).flatMap(backInStockService::announce);
    }
}
