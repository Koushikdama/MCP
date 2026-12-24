package com.shopmcp.product.controller;

import com.shopmcp.product.config.OpenApiConfig;
import com.shopmcp.product.dto.request.ProductSearchCriteria;
import com.shopmcp.product.dto.request.ProductSearchRequest;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ProductDetailResponse;
import com.shopmcp.product.dto.response.ProductSummaryResponse;
import com.shopmcp.product.service.CatalogViewerResolver;
import com.shopmcp.product.service.ProductQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.hibernate.validator.constraints.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/products")
@Tag(name = "products")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class ProductController {

    private final ProductQueryService productQueryService;
    private final CatalogViewerResolver catalogViewerResolver;

    public ProductController(ProductQueryService productQueryService, CatalogViewerResolver catalogViewerResolver) {
        this.productQueryService = productQueryService;
        this.catalogViewerResolver = catalogViewerResolver;
    }

    @GetMapping
    @Operation(summary = "Search products",
            description = "Visible products enriched with stock and store name, without the caller's own store. "
                    + "With products:read, or with "
                    + "store:manage and vendorId set to the caller's own store: any status, hidden products, "
                    + "the status filter, the managed sort fields and the managed fields.")
    public Mono<PageResponse<ProductSummaryResponse>> search(
            @ParameterObject @Valid @ModelAttribute ProductSearchCriteria criteria) {
        return catalogViewerResolver.forSearch(criteria.vendorId())
                .flatMap(viewer -> productQueryService.search(criteria, viewer));
    }

    @PostMapping("/search")
    @Operation(summary = "Search products with a request body",
            description = "Filters by keyword, category, vendor, status, price or creation date, with paging and "
                    + "sorting. Scope CATALOG is the shop: visible products without the caller's own store, or every "
                    + "product with products:read. Scope MY_STORE is the caller's own store in any status.")
    public Mono<PageResponse<ProductSummaryResponse>> find(@Valid @RequestBody ProductSearchRequest request) {
        return catalogViewerResolver.forScope(request.scope(), request.vendorId())
                .flatMap(viewer -> productQueryService.find(request, viewer));
    }

    @GetMapping("/{productId}")
    @Operation(summary = "Product detail",
            description = "Images, attributes, breadcrumb, vendor and availability. With products:read, or for "
                    + "the owning store with store:manage: any status, plus the managed fields.")
    public Mono<ProductDetailResponse> getById(@PathVariable @UUID String productId) {
        return catalogViewerResolver.forDetail()
                .flatMap(viewer -> productQueryService.findById(productId, viewer));
    }
}
