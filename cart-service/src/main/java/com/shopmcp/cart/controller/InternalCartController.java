package com.shopmcp.cart.controller;

import com.shopmcp.cart.dto.response.CartDto;
import com.shopmcp.cart.service.CartService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.hibernate.validator.constraints.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/carts")
@Tag(name = "internal", description = "Service-to-service cart operations")
public class InternalCartController {

    private final CartService cartService;

    public InternalCartController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping("/{userId}")
    @Operation(summary = "Get a raw cart", description = "Raw cart lines without enrichment, empty when no cart exists.")
    @ApiResponse(responseCode = "200", description = "Raw cart lines")
    @ApiResponse(responseCode = "400", description = "userId is not a UUID")
    public Mono<CartDto> getRawCart(@PathVariable @UUID String userId) {
        return cartService.getRaw(userId);
    }

    @DeleteMapping("/{userId}")
    @Operation(summary = "Clear a cart", description = "Deletes a user's cart after checkout. Idempotent.")
    @ApiResponse(responseCode = "204", description = "Cart cleared")
    @ApiResponse(responseCode = "400", description = "userId is not a UUID")
    public Mono<ResponseEntity<Void>> clearCart(@PathVariable @UUID String userId) {
        return cartService.clear(userId)
                .then(Mono.fromSupplier(() -> ResponseEntity.noContent().build()));
    }
}
