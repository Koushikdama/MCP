package com.shopmcp.vendor.controller;

import com.shopmcp.vendor.dto.request.InternalVendorSearchRequest;
import com.shopmcp.vendor.dto.request.UpdateRatingRequest;
import com.shopmcp.vendor.dto.request.VendorBatchRequest;
import com.shopmcp.vendor.dto.response.PageResponse;
import com.shopmcp.vendor.dto.response.VendorCountsResponse;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.dto.response.VendorSummaryResponse;
import com.shopmcp.vendor.service.VendorModerationService;
import com.shopmcp.vendor.service.VendorService;
import com.shopmcp.vendor.validation.ValidationPatterns;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/vendors")
@Tag(name = "internal", description = "Service-to-service vendor lookups")
public class InternalVendorController {

    private final VendorService vendorService;
    private final VendorModerationService vendorModerationService;

    public InternalVendorController(VendorService vendorService,
                                    VendorModerationService vendorModerationService) {
        this.vendorService = vendorService;
        this.vendorModerationService = vendorModerationService;
    }

    @GetMapping("/by-user/{userId}")
    @Operation(summary = "Vendor of a user", description = "Returns the vendor in any status")
    public Mono<VendorSummaryResponse> getByUserId(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String userId) {
        return vendorService.findByUserId(userId);
    }

    @PostMapping("/search")
    @Operation(summary = "Search vendors", description = "Used by the platform dashboard in order-service")
    public Mono<PageResponse<VendorDetailResponse>> search(@Valid @RequestBody InternalVendorSearchRequest request) {
        return vendorModerationService.search(request);
    }

    @GetMapping("/summary")
    @Operation(summary = "Vendor counts", description = "Totals by status and applications in a period")
    public Mono<VendorCountsResponse> counts(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return vendorModerationService.counts(from, to);
    }

    @PostMapping("/batch")
    @Operation(summary = "Vendors by ids", description = "At most 100 ids, unknown ids are omitted")
    public Flux<VendorSummaryResponse> batch(@Valid @RequestBody VendorBatchRequest request) {
        return vendorService.findByIds(request.vendorIds());
    }

    @PutMapping("/{vendorId}/rating")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Replace the store rating", description = "Absolute values sent by product-service")
    public Mono<Void> updateRating(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String vendorId,
            @Valid @RequestBody UpdateRatingRequest request) {
        return vendorService.updateRating(vendorId, request);
    }
}
