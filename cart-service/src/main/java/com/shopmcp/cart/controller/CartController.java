package com.shopmcp.cart.controller;

import com.shopmcp.cart.config.OpenApiConfig;
import com.shopmcp.cart.dto.request.AddCartItemRequest;
import com.shopmcp.cart.dto.request.UpdateCartItemRequest;
import com.shopmcp.cart.dto.response.CartResponse;
import com.shopmcp.cart.security.CurrentUserResolver;
import com.shopmcp.cart.service.CartService;
import com.shopmcp.cart.service.CartViewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.hibernate.validator.constraints.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/cart")
@Tag(name = "cart", description = "The signed-in user's shopping cart")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class CartController {

    private final CartService cartService;
    private final CartViewService cartViewService;
    private final CurrentUserResolver currentUserResolver;

    public CartController(CartService cartService, CartViewService cartViewService,
                          CurrentUserResolver currentUserResolver) {
        this.cartService = cartService;
        this.cartViewService = cartViewService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "Get my cart", description = "Returns the cart enriched live with product data and stock.")
    @ApiResponse(responseCode = "200", description = "The enriched cart, empty when no cart exists")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired token")
    @ApiResponse(responseCode = "503", description = "product-service unavailable")
    @ApiResponse(responseCode = "504", description = "product-service timed out")
    public Mono<CartResponse> getCart() {
        return currentUserResolver.currentUserId().flatMap(cartViewService::view);
    }

    @PostMapping("/items")
    @Operation(summary = "Add a product", description = "Creates the cart lazily and increments an existing line.")
    @ApiResponse(responseCode = "200", description = "The enriched cart after the add")
    @ApiResponse(responseCode = "400", description = "Validation failed or maximum quantity exceeded")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired token")
    @ApiResponse(responseCode = "404", description = "Product not found")
    @ApiResponse(responseCode = "409", description = "Not purchasable, cart limit reached or insufficient stock")
    @ApiResponse(responseCode = "503", description = "product-service unavailable")
    @ApiResponse(responseCode = "504", description = "product-service timed out")
    public Mono<CartResponse> addItem(@Valid @RequestBody AddCartItemRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> cartService.addItem(userId, request)
                        .then(Mono.defer(() -> cartViewService.view(userId))));
    }

    @PatchMapping("/items/{productId}")
    @Operation(summary = "Set the quantity of a line", description = "Sets an absolute quantity between 1 and 10.")
    @ApiResponse(responseCode = "200", description = "The enriched cart after the update")
    @ApiResponse(responseCode = "400", description = "Validation failed")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired token")
    @ApiResponse(responseCode = "404", description = "Product not in the cart or removed from the catalog")
    @ApiResponse(responseCode = "409", description = "Not purchasable or insufficient stock")
    @ApiResponse(responseCode = "503", description = "product-service unavailable")
    @ApiResponse(responseCode = "504", description = "product-service timed out")
    public Mono<CartResponse> updateItem(@PathVariable @UUID String productId,
                                         @Valid @RequestBody UpdateCartItemRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> cartService.updateItem(userId, productId, request.quantity())
                        .then(Mono.defer(() -> cartViewService.view(userId))));
    }

    @DeleteMapping("/items/{productId}")
    @Operation(summary = "Remove a line", description = "Removes one product from the cart.")
    @ApiResponse(responseCode = "204", description = "Line removed")
    @ApiResponse(responseCode = "400", description = "Validation failed")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired token")
    @ApiResponse(responseCode = "404", description = "Product not in the cart")
    public Mono<ResponseEntity<Void>> removeItem(@PathVariable @UUID String productId) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> cartService.removeItem(userId, productId))
                .then(Mono.fromSupplier(() -> ResponseEntity.noContent().build()));
    }

    @DeleteMapping
    @Operation(summary = "Clear my cart", description = "Deletes the whole cart. Succeeds when there is no cart.")
    @ApiResponse(responseCode = "204", description = "Cart cleared")
    @ApiResponse(responseCode = "401", description = "Missing, invalid or expired token")
    public Mono<ResponseEntity<Void>> clear() {
        return currentUserResolver.currentUserId()
                .flatMap(cartService::clear)
                .then(Mono.fromSupplier(() -> ResponseEntity.noContent().build()));
    }
}
