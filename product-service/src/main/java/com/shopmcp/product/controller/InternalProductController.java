package com.shopmcp.product.controller;

import com.shopmcp.product.dto.request.ProductBatchRequest;
import com.shopmcp.product.dto.request.UpdateVendorVisibilityRequest;
import com.shopmcp.product.dto.response.ProductSnapshotResponse;
import com.shopmcp.product.dto.response.VisibilityUpdateResponse;
import com.shopmcp.product.service.InternalProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/products")
@Tag(name = "internal")
public class InternalProductController {

    private static final String VENDOR_ID = "vendorId";

    private final InternalProductService internalProductService;

    public InternalProductController(InternalProductService internalProductService) {
        this.internalProductService = internalProductService;
    }

    @PostMapping("/batch")
    @Operation(summary = "Product batch snapshot", description = "Snapshots for cart and order, unknown ids omitted.")
    public Flux<ProductSnapshotResponse> batch(@Valid @RequestBody ProductBatchRequest request) {
        return internalProductService.findSnapshots(request);
    }

    @PatchMapping("/by-vendor/{vendorId}/visibility")
    @Operation(summary = "Update vendor visibility", description = "Hides or shows all products of a vendor.")
    public Mono<VisibilityUpdateResponse> updateVisibility(@PathVariable String vendorId,
                                                           @Valid @RequestBody UpdateVendorVisibilityRequest request) {
        return PathIds.uuid(VENDOR_ID, vendorId)
                .flatMap(id -> internalProductService.updateVendorVisibility(id, request.vendorActive()));
    }
}
