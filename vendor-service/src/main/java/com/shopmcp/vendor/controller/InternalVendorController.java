package com.shopmcp.vendor.controller;

import com.shopmcp.vendor.dto.request.VendorBatchRequest;
import com.shopmcp.vendor.dto.response.VendorSummaryResponse;
import com.shopmcp.vendor.service.VendorService;
import com.shopmcp.vendor.validation.ValidationPatterns;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/vendors")
@Tag(name = "internal", description = "Service-to-service vendor lookups")
public class InternalVendorController {

    private final VendorService vendorService;

    public InternalVendorController(VendorService vendorService) {
        this.vendorService = vendorService;
    }

    @GetMapping("/by-user/{userId}")
    @Operation(summary = "Vendor of a user", description = "Returns the vendor in any status")
    public Mono<VendorSummaryResponse> getByUserId(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String userId) {
        return vendorService.findByUserId(userId);
    }

    @PostMapping("/batch")
    @Operation(summary = "Vendors by ids", description = "At most 100 ids, unknown ids are omitted")
    public Flux<VendorSummaryResponse> batch(@Valid @RequestBody VendorBatchRequest request) {
        return vendorService.findByIds(request.vendorIds());
    }
}
