package com.shopmcp.vendor.controller;

import com.shopmcp.vendor.config.OpenApiConfig;
import com.shopmcp.vendor.dto.request.ApplyVendorRequest;
import com.shopmcp.vendor.dto.request.UpdateVendorProfileRequest;
import com.shopmcp.vendor.dto.response.PageResponse;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.dto.response.VendorResponse;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.exception.ValidationException;
import com.shopmcp.vendor.security.CurrentUserResolver;
import com.shopmcp.vendor.security.Permission;
import com.shopmcp.vendor.service.VendorModerationService;
import com.shopmcp.vendor.service.VendorService;
import com.shopmcp.vendor.validation.ValidationPatterns;
import com.shopmcp.vendor.web.PageQuery;
import com.shopmcp.vendor.web.SortQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Arrays;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping(VendorController.BASE_PATH)
@Tag(name = "vendors", description = "Store directory and the caller's own vendor profile")
public class VendorController {

    public static final String BASE_PATH = "/api/vendors";
    public static final String ME_PATH = BASE_PATH + "/me";

    private static final String STATUS_PARAMETER = "status";
    private static final String STATUS_MESSAGE = "must be one of " + Arrays.toString(VendorStatus.values());

    private final VendorService vendorService;
    private final VendorModerationService vendorModerationService;
    private final CurrentUserResolver currentUserResolver;

    public VendorController(VendorService vendorService, VendorModerationService vendorModerationService,
                            CurrentUserResolver currentUserResolver) {
        this.vendorService = vendorService;
        this.vendorModerationService = vendorModerationService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "List stores",
            description = "Approved vendors sorted by store name; with vendors:read every status, the status "
                    + "filter, sorting and private fields")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<PageResponse<VendorDetailResponse>> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) @Size(max = ValidationPatterns.SEARCH_MAX) String search,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sort) {
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.hasPermission(Permission.VENDORS_READ)
                .flatMap(fullView -> fullView
                        ? vendorModerationService.list(parseStatus(status), search, pageQuery, parseSort(sort))
                        : vendorService.listApproved(search, pageQuery));
    }

    @GetMapping("/{vendorId}")
    @Operation(summary = "Store page",
            description = "Unknown or non-approved vendors return 404; with vendors:read any status, private "
                    + "fields and the status history")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<VendorDetailResponse> getById(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
            String vendorId) {
        return currentUserResolver.hasPermission(Permission.VENDORS_READ)
                .flatMap(fullView -> fullView
                        ? vendorModerationService.get(vendorId)
                        : vendorService.getApproved(vendorId));
    }

    @PostMapping("/apply")
    @Operation(summary = "Apply to become a vendor", description = "Creates or re-submits the caller's application")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<ResponseEntity<VendorResponse>> apply(@Valid @RequestBody ApplyVendorRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(user -> vendorService.apply(user, request))
                .map(response -> ResponseEntity.created(URI.create(ME_PATH)).body(response));
    }

    @GetMapping("/me")
    @Operation(summary = "My vendor profile", description = "The caller's application or store in any status")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<VendorResponse> getMine() {
        return currentUserResolver.currentUser().flatMap(vendorService::getMine);
    }

    @PutMapping("/me")
    @Operation(summary = "Update my store profile", description = "Approved vendors only, GSTIN is not editable")
    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
    public Mono<VendorResponse> updateMine(@Valid @RequestBody UpdateVendorProfileRequest request) {
        return currentUserResolver.currentUser().flatMap(user -> vendorService.updateMine(user, request));
    }

    private static SortQuery parseSort(String sort) {
        return SortQuery.parse(sort, VendorModerationService.sortableFields(), VendorModerationService.DEFAULT_SORT);
    }

    private static VendorStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        return Arrays.stream(VendorStatus.values())
                .filter(candidate -> candidate.name().equals(status))
                .findFirst()
                .orElseThrow(() -> new ValidationException(STATUS_PARAMETER, STATUS_MESSAGE, status));
    }
}
