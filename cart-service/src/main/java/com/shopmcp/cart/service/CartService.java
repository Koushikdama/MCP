package com.shopmcp.cart.service;

import com.shopmcp.cart.client.InventoryClient;
import com.shopmcp.cart.client.ProductClient;
import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.config.CartProperties;
import com.shopmcp.cart.dto.request.AddCartItemRequest;
import com.shopmcp.cart.dto.response.CartDto;
import com.shopmcp.cart.dto.response.UnavailableItemDto;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import com.shopmcp.cart.exception.CartItemNotFoundException;
import com.shopmcp.cart.exception.CartLimitReachedException;
import com.shopmcp.cart.exception.InsufficientStockException;
import com.shopmcp.cart.exception.MaxQuantityExceededException;
import com.shopmcp.cart.exception.ProductNotFoundException;
import com.shopmcp.cart.exception.ProductNotPurchasableException;
import com.shopmcp.cart.mapper.CartMapper;
import com.shopmcp.cart.repository.CartRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class CartService {

    private static final Logger log = LoggerFactory.getLogger(CartService.class);

    private final CartRepository cartRepository;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;
    private final OwnProductPolicy ownProductPolicy;
    private final CartProperties properties;
    private final Clock clock;

    public CartService(CartRepository cartRepository, ProductClient productClient, InventoryClient inventoryClient,
                       OwnProductPolicy ownProductPolicy, CartProperties properties, Clock clock) {
        this.cartRepository = cartRepository;
        this.productClient = productClient;
        this.inventoryClient = inventoryClient;
        this.ownProductPolicy = ownProductPolicy;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<Void> addItem(String userId, AddCartItemRequest request) {
        String productId = request.productId();
        int quantity = request.quantity();
        return cartRepository.findByUserId(userId)
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(cart -> verifyPurchasable(userId, productId, checkAddLimits(cart, productId, quantity)))
                .then(Mono.defer(() -> cartRepository.update(userId,
                        current -> applyAdd(userId, current, productId, quantity))))
                .then();
    }

    public Mono<Void> updateItem(String userId, String productId, int quantity) {
        if (quantity > properties.maxQuantityPerLine()) {
            return Mono.error(MaxQuantityExceededException.limit(properties.maxQuantityPerLine()));
        }
        return cartRepository.findByUserId(userId)
                .flatMap(cart -> Mono.justOrEmpty(cart.line(productId)))
                .switchIfEmpty(Mono.error(() -> new CartItemNotFoundException(productId)))
                .flatMap(line -> changeQuantity(userId, line, quantity));
    }

    public Mono<Void> removeItem(String userId, String productId) {
        return cartRepository.update(userId, current -> applyRemoval(current, productId)).then();
    }

    public Mono<Void> clear(String userId) {
        return cartRepository.deleteByUserId(userId);
    }

    public Mono<CartDto> getRaw(String userId) {
        return cartRepository.findByUserId(userId)
                .map(CartMapper::toDto)
                .switchIfEmpty(Mono.fromSupplier(() -> CartMapper.empty(userId)));
    }

    private Mono<Void> changeQuantity(String userId, CartItem line, int quantity) {
        if (quantity == line.quantity()) {
            return Mono.empty();
        }
        Mono<Void> checks = quantity > line.quantity()
                ? verifyPurchasable(userId, line.productId(), quantity)
                : Mono.empty();
        return checks
                .then(Mono.defer(() -> cartRepository.update(userId,
                        current -> applyQuantity(current, line.productId(), quantity))))
                .then();
    }

    private int checkAddLimits(Optional<Cart> cart, String productId, int quantity) {
        int existing = cart.map(current -> current.quantityOf(productId)).orElse(0);
        int newQuantity = existing + quantity;
        if (newQuantity > properties.maxQuantityPerLine()) {
            throw MaxQuantityExceededException.alreadyInCart(existing, properties.maxQuantityPerLine());
        }
        boolean newLine = cart.map(current -> !current.contains(productId)).orElse(true);
        int lineCount = cart.map(Cart::lineCount).orElse(0);
        if (newLine && lineCount >= properties.maxLines()) {
            throw new CartLimitReachedException(properties.maxLines());
        }
        return newQuantity;
    }

    private Mono<Void> verifyPurchasable(String userId, String productId, int requestedQuantity) {
        return productClient.findByIds(List.of(productId))
                .filter(product -> productId.equals(product.id()))
                .next()
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                .flatMap(product -> product.purchasable()
                        ? ownProductPolicy.requireOtherStore(userId, product)
                                .then(Mono.defer(() -> verifyStock(product, requestedQuantity)))
                        : Mono.error(new ProductNotPurchasableException(product.name())));
    }

    private Mono<Void> verifyStock(ProductSnapshotDto product, int requestedQuantity) {
        return inventoryClient.availability(List.of(product.id()))
                .filter(availability -> product.id().equals(availability.productId()))
                .next()
                .map(AvailabilityDto::availableQuantity)
                .defaultIfEmpty(0)
                .flatMap(available -> requestedQuantity > available
                        ? Mono.<Void>error(new InsufficientStockException(product.name(),
                                new UnavailableItemDto(product.id(), requestedQuantity, available)))
                        : Mono.<Void>empty())
                .onErrorResume(DownstreamFailures::isDownstreamFailure, error -> {
                    log.atWarn().setMessage("Stock check skipped, inventory-service unavailable")
                            .addKeyValue("productId", product.id())
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                });
    }

    private Cart applyAdd(String userId, Optional<Cart> current, String productId, int quantity) {
        Instant now = clock.instant();
        Cart cart = current.orElseGet(() -> Cart.create(userId, now));
        checkAddLimits(Optional.of(cart), productId, quantity);
        CartItem line = cart.line(productId)
                .map(existing -> existing.withQuantity(existing.quantity() + quantity, now))
                .orElseGet(() -> CartItem.newLine(productId, quantity, now));
        return cart.withLine(line, now);
    }

    private Cart applyQuantity(Optional<Cart> current, String productId, int quantity) {
        Instant now = clock.instant();
        Cart cart = current.orElseThrow(() -> new CartItemNotFoundException(productId));
        CartItem line = cart.line(productId).orElseThrow(() -> new CartItemNotFoundException(productId));
        return cart.withLine(line.withQuantity(quantity, now), now);
    }

    private Cart applyRemoval(Optional<Cart> current, String productId) {
        Cart cart = current.filter(existing -> existing.contains(productId))
                .orElseThrow(() -> new CartItemNotFoundException(productId));
        return cart.withoutLine(productId, clock.instant());
    }
}
