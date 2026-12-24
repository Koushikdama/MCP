package com.shopmcp.product.controller;

import com.shopmcp.product.config.OpenApiConfig;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.WishlistItemResponse;
import com.shopmcp.product.security.CurrentUserResolver;
import com.shopmcp.product.service.WishlistService;
import com.shopmcp.product.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/wishlist")
@Tag(name = "wishlist")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class WishlistController {

    private static final String PRODUCT_ID = "productId";

    private final WishlistService wishlistService;
    private final CurrentUserResolver currentUserResolver;

    public WishlistController(WishlistService wishlistService, CurrentUserResolver currentUserResolver) {
        this.wishlistService = wishlistService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "My wishlist",
            description = "Newest first. A product no longer for sale keeps its name only, with available false.")
    public Mono<PageResponse<WishlistItemResponse>> list(@RequestParam(required = false) Integer page,
                                                         @RequestParam(required = false) Integer size) {
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUser().flatMap(user -> wishlistService.list(user, pageQuery));
    }

    @PutMapping("/{productId}")
    @Operation(summary = "Save a product",
            description = "201 when added, 200 when it was already saved. The customer is told when it is back in "
                    + "stock.")
    public Mono<ResponseEntity<WishlistItemResponse>> add(@PathVariable String productId) {
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> currentUserResolver.currentUser().flatMap(user -> wishlistService.add(user, id)))
                .map(entry -> ResponseEntity.status(entry.created() ? HttpStatus.CREATED : HttpStatus.OK)
                        .body(entry.item()));
    }

    @DeleteMapping("/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a product")
    public Mono<Void> remove(@PathVariable String productId) {
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> currentUserResolver.currentUser().flatMap(user -> wishlistService.remove(user, id)));
    }
}
