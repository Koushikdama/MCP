package com.shopmcp.cart.service;

import com.shopmcp.cart.client.InventoryClient;
import com.shopmcp.cart.client.ProductClient;
import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.dto.response.CartResponse;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.mapper.CartViewAssembler;
import com.shopmcp.cart.repository.CartRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class CartViewService {

    private static final Logger log = LoggerFactory.getLogger(CartViewService.class);

    private final CartRepository cartRepository;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;
    private final CartViewAssembler assembler;

    public CartViewService(CartRepository cartRepository, ProductClient productClient,
                           InventoryClient inventoryClient, CartViewAssembler assembler) {
        this.cartRepository = cartRepository;
        this.productClient = productClient;
        this.inventoryClient = inventoryClient;
        this.assembler = assembler;
    }

    public Mono<CartResponse> view(String userId) {
        return cartRepository.findByUserId(userId)
                .flatMap(this::enrich)
                .switchIfEmpty(Mono.fromSupplier(CartViewAssembler::empty));
    }

    private Mono<CartResponse> enrich(Cart cart) {
        if (cart.isEmpty()) {
            return Mono.fromSupplier(() -> assembler.assemble(cart, Map.of(), Optional.of(Map.of())));
        }
        List<String> productIds = cart.productIds();
        Mono<Map<String, ProductSnapshotDto>> products = productClient.findByIds(productIds)
                .collectMap(ProductSnapshotDto::id);
        Mono<Optional<Map<String, AvailabilityDto>>> availability = inventoryClient.availability(productIds)
                .collectMap(AvailabilityDto::productId)
                .map(Optional::of)
                .onErrorResume(DownstreamFailures::isDownstreamFailure, error -> {
                    log.atWarn().setMessage("Cart shown without stock, inventory-service unavailable")
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.just(Optional.empty());
                });
        return Mono.zip(products, availability)
                .map(result -> assembler.assemble(cart, result.getT1(), result.getT2()));
    }
}
