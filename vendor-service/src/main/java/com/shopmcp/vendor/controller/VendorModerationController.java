package com.shopmcp.vendor.controller;

import com.shopmcp.vendor.config.OpenApiConfig;
import com.shopmcp.vendor.dto.request.VendorStatusReasonRequest;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.security.CurrentUserResolver;
import com.shopmcp.vendor.service.VendorModerationService;
import com.shopmcp.vendor.validation.ValidationPatterns;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping(VendorController.BASE_PATH)
@Tag(name = "vendor-moderation", description = "Vendor review and lifecycle transitions")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class VendorModerationController {

    private final VendorModerationService vendorModerationService;
    private final CurrentUserResolver currentUserResolver;

    public VendorModerationController(VendorModerationService vendorModerationService,
                                      CurrentUserResolver currentUserResolver) {
        this.vendorModerationService = vendorModerationService;
        this.currentUserResolver = currentUserResolver;
    }

    @PostMapping("/{vendorId}/approve")
    @Operation(summary = "Approve a pending application",
            description = "Grants the VENDOR role first. Admins cannot approve their own store")
    public Mono<VendorDetailResponse> approve(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String vendorId) {
        return currentUserResolver.currentUser().flatMap(actor -> vendorModerationService.approve(vendorId, actor));
    }

    @PostMapping("/{vendorId}/reject")
    @Operation(summary = "Reject a pending application", description = "The reason is shown to the applicant")
    public Mono<VendorDetailResponse> reject(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String vendorId,
            @Valid @RequestBody VendorStatusReasonRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(actor -> vendorModerationService.reject(vendorId, request.reason(), actor));
    }

    @PostMapping("/{vendorId}/suspend")
    @Operation(summary = "Suspend an approved vendor", description = "Hides the vendor's products first")
    public Mono<VendorDetailResponse> suspend(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String vendorId,
            @Valid @RequestBody VendorStatusReasonRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(actor -> vendorModerationService.suspend(vendorId, request.reason(), actor));
    }

    @PostMapping("/{vendorId}/reactivate")
    @Operation(summary = "Reactivate a suspended vendor",
            description = "Shows the vendor's products first. Admins cannot reactivate their own store")
    public Mono<VendorDetailResponse> reactivate(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String vendorId) {
        return currentUserResolver.currentUser()
                .flatMap(actor -> vendorModerationService.reactivate(vendorId, actor));
    }
}
