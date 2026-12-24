package com.shopmcp.cart.service;

import static com.shopmcp.cart.service.CartFixtures.AIRDOPES;
import static com.shopmcp.cart.service.CartFixtures.MIXER;
import static com.shopmcp.cart.service.CartFixtures.NOW;
import static com.shopmcp.cart.service.CartFixtures.USER_ID;
import static com.shopmcp.cart.service.CartFixtures.WATCH;
import static com.shopmcp.cart.service.CartFixtures.cartWith;
import static com.shopmcp.cart.service.CartFixtures.fullCart;
import static com.shopmcp.cart.service.CartFixtures.line;
import static com.shopmcp.cart.service.CartFixtures.product;
import static com.shopmcp.cart.service.CartFixtures.stock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.cart.client.InventoryClient;
import com.shopmcp.cart.client.ProductClient;
import com.shopmcp.cart.client.VendorClient;
import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.config.CartProperties;
import com.shopmcp.cart.dto.request.AddCartItemRequest;
import com.shopmcp.cart.dto.response.CartLineDto;
import com.shopmcp.cart.dto.response.UnavailableItemDto;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import com.shopmcp.cart.exception.CartItemNotFoundException;
import com.shopmcp.cart.exception.CartLimitReachedException;
import com.shopmcp.cart.exception.DownstreamTimeoutException;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import com.shopmcp.cart.exception.InsufficientStockException;
import com.shopmcp.cart.exception.MaxQuantityExceededException;
import com.shopmcp.cart.exception.ProductNotFoundException;
import com.shopmcp.cart.exception.ProductNotPurchasableException;
import com.shopmcp.cart.exception.ShopException;
import com.shopmcp.cart.repository.CartRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class CartServiceTest {

    private static final CartProperties PROPERTIES = new CartProperties(50, 10, Duration.ofSeconds(2));

    @Mock
    private CartRepository cartRepository;
    @Mock
    private ProductClient productClient;
    @Mock
    private InventoryClient inventoryClient;
    @Mock
    private VendorClient vendorClient;

    private final AtomicReference<Cart> stored = new AtomicReference<>();
    private CartService cartService;

    @BeforeEach
    void setUp() {
        cartService = new CartService(cartRepository, productClient, inventoryClient,
                new OwnProductPolicy(vendorClient), PROPERTIES,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void firstAddCreatesTheCartWithOneLine() {
        givenStoredCart(null);
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", true));
        givenStock(stock(AIRDOPES, 48));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 2))).verifyComplete();

        assertThat(stored.get().userId()).isEqualTo(USER_ID);
        assertThat(stored.get().quantityOf(AIRDOPES)).isEqualTo(2);
        assertThat(stored.get().createdAt()).isEqualTo(NOW);
        assertThat(stored.get().items().getFirst().addedAt()).isEqualTo(NOW);
    }

    @Test
    void addingAnExistingProductIncrementsItsLine() {
        givenStoredCart(cartWith(line(AIRDOPES, 3), line(MIXER, 1)));
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", true));
        givenStock(stock(AIRDOPES, 48));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 2))).verifyComplete();

        assertThat(stored.get().lineCount()).isEqualTo(2);
        assertThat(stored.get().quantityOf(AIRDOPES)).isEqualTo(5);
        assertThat(stored.get().updatedAt()).isEqualTo(NOW);
        assertThat(stored.get().line(AIRDOPES).orElseThrow().addedAt()).isEqualTo(CartFixtures.CREATED);
    }

    @Test
    void addBeyondTenFailsBeforeAnyDownstreamCall() {
        givenStoredCart(cartWith(line(AIRDOPES, 8)));

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 3)))
                .expectErrorSatisfies(error -> assertThat(error)
                        .isInstanceOf(MaxQuantityExceededException.class)
                        .hasMessage("You already have 8 of this product in your cart. The maximum is 10 per product."))
                .verify();

        verify(productClient, never()).findByIds(anyCollection());
        verify(cartRepository, never()).update(any(), any());
    }

    @Test
    void addingTheFiftyFirstProductFails() {
        givenStoredCart(fullCart(50));

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 1)))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error).getCode())
                        .isEqualTo("CART_LIMIT_REACHED"))
                .verify();

        verify(productClient, never()).findByIds(anyCollection());
    }

    @Test
    void incrementingALineInAFullCartIsAllowed() {
        Cart full = fullCart(50);
        String existing = full.items().getFirst().productId();
        givenStoredCart(full);
        givenProducts(product(existing, "Existing", "10.00", true));
        givenStock(stock(existing, 100));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(existing, 1))).verifyComplete();

        assertThat(stored.get().quantityOf(existing)).isEqualTo(2);
    }

    @Test
    void limitsAreRecheckedInsideTheTransaction() {
        givenStoredCart(cartWith(line(AIRDOPES, 5)));
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", true));
        givenStock(stock(AIRDOPES, 48));
        when(cartRepository.update(eq(USER_ID), any())).thenAnswer(invocation -> {
            Function<Optional<Cart>, Cart> change = invocation.getArgument(1);
            return Mono.fromCallable(() -> change.apply(Optional.of(cartWith(line(AIRDOPES, 9)))));
        });

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 2)))
                .expectError(MaxQuantityExceededException.class)
                .verify();
    }

    @Test
    void lineLimitIsRecheckedInsideTheTransaction() {
        givenStoredCart(fullCart(49));
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", true));
        givenStock(stock(AIRDOPES, 48));
        when(cartRepository.update(eq(USER_ID), any())).thenAnswer(invocation -> {
            Function<Optional<Cart>, Cart> change = invocation.getArgument(1);
            return Mono.fromCallable(() -> change.apply(Optional.of(fullCart(50))));
        });

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 1)))
                .expectError(CartLimitReachedException.class)
                .verify();
    }

    @Test
    void unknownProductCannotBeAdded() {
        givenStoredCart(null);
        givenProducts();

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 1)))
                .expectError(ProductNotFoundException.class)
                .verify();

        verify(cartRepository, never()).update(any(), any());
    }

    @Test
    void notPurchasableProductCannotBeAdded() {
        givenStoredCart(null);
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", false));

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 1)))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error).getCode())
                        .isEqualTo("PRODUCT_NOT_PURCHASABLE"))
                .verify();

        verify(inventoryClient, never()).availability(anyCollection());
        verify(cartRepository, never()).update(any(), any());
    }

    @Test
    void addBeyondAvailableStockReportsTheUnavailableItem() {
        givenStoredCart(cartWith(line(WATCH, 5)));
        givenProducts(product(WATCH, "Noise ColorFit Pulse 2", "1799.00", true));
        givenStock(stock(WATCH, 3));

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(WATCH, 1)))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(InsufficientStockException.class)
                            .hasMessage("Only 3 unit(s) of 'Noise ColorFit Pulse 2' are available.");
                    assertThat(((ShopException) error).getProperties())
                            .containsEntry(InsufficientStockException.UNAVAILABLE_ITEMS,
                                    List.of(new UnavailableItemDto(WATCH, 6, 3)));
                })
                .verify();

        verify(cartRepository, never()).update(any(), any());
    }

    @Test
    void productMissingFromInventoryCountsAsZeroStock() {
        givenStoredCart(null);
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", true));
        givenStock();

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 1)))
                .expectError(InsufficientStockException.class)
                .verify();
    }

    @Test
    void addSkipsTheStockCheckWhenInventoryIsDown() {
        givenStoredCart(null);
        givenProducts(product(AIRDOPES, "Airdopes", "1299.00", true));
        when(inventoryClient.availability(anyCollection()))
                .thenReturn(Flux.error(new DownstreamUnavailableException("inventory-service", null)));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 4))).verifyComplete();

        assertThat(stored.get().quantityOf(AIRDOPES)).isEqualTo(4);
    }

    @Test
    void addFailsWhenProductServiceIsDown() {
        givenStoredCart(null);
        when(productClient.findByIds(anyCollection()))
                .thenReturn(Flux.error(new DownstreamTimeoutException("product-service", null)));

        StepVerifier.create(cartService.addItem(USER_ID, new AddCartItemRequest(AIRDOPES, 1)))
                .expectError(DownstreamTimeoutException.class)
                .verify();

        verify(cartRepository, never()).update(any(), any());
    }

    @Test
    void decreaseNeverCallsDownstreamServices() {
        givenStoredCart(cartWith(line(WATCH, 5)));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 3)).verifyComplete();

        assertThat(stored.get().quantityOf(WATCH)).isEqualTo(3);
        verify(productClient, never()).findByIds(anyCollection());
        verify(inventoryClient, never()).availability(anyCollection());
    }

    @Test
    void increaseChecksStock() {
        givenStoredCart(cartWith(line(WATCH, 2)));
        givenProducts(product(WATCH, "Noise ColorFit Pulse 2", "1799.00", true));
        givenStock(stock(WATCH, 3));

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 4))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error).getProperties())
                        .containsEntry(InsufficientStockException.UNAVAILABLE_ITEMS,
                                List.of(new UnavailableItemDto(WATCH, 4, 3))))
                .verify();
    }

    @Test
    void increaseOfANotPurchasableProductFails() {
        givenStoredCart(cartWith(line(WATCH, 2)));
        givenProducts(product(WATCH, "Noise ColorFit Pulse 2", "1799.00", false));

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 3))
                .expectError(ProductNotPurchasableException.class)
                .verify();
    }

    @Test
    void increaseWithinStockIsSaved() {
        givenStoredCart(cartWith(line(WATCH, 2)));
        givenProducts(product(WATCH, "Noise ColorFit Pulse 2", "1799.00", true));
        givenStock(stock(WATCH, 30));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 7)).verifyComplete();

        assertThat(stored.get().quantityOf(WATCH)).isEqualTo(7);
    }

    @Test
    void sameQuantityWritesNothing() {
        givenStoredCart(cartWith(line(WATCH, 2)));

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 2)).verifyComplete();

        verify(cartRepository, never()).update(any(), any());
    }

    @Test
    void updatingAProductNotInTheCartFails() {
        givenStoredCart(cartWith(line(MIXER, 1)));

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 2))
                .expectError(CartItemNotFoundException.class)
                .verify();
    }

    @Test
    void updatingWithoutACartFails() {
        givenStoredCart(null);

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 2))
                .expectError(CartItemNotFoundException.class)
                .verify();
    }

    @Test
    void lineRemovedConcurrentlyDuringUpdateFails() {
        givenStoredCart(cartWith(line(WATCH, 5)));
        when(cartRepository.update(eq(USER_ID), any())).thenAnswer(invocation -> {
            Function<Optional<Cart>, Cart> change = invocation.getArgument(1);
            return Mono.fromCallable(() -> change.apply(Optional.of(cartWith(line(MIXER, 1)))));
        });

        StepVerifier.create(cartService.updateItem(USER_ID, WATCH, 3))
                .expectError(CartItemNotFoundException.class)
                .verify();
    }

    @Test
    void removeDeletesOnlyThatLine() {
        stored.set(cartWith(line(WATCH, 5), line(MIXER, 1)));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.removeItem(USER_ID, WATCH)).verifyComplete();

        assertThat(stored.get().productIds()).containsExactly(MIXER);
        assertThat(stored.get().updatedAt()).isEqualTo(NOW);
    }

    @Test
    void removingAMissingLineFails() {
        stored.set(cartWith(line(MIXER, 1)));
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.removeItem(USER_ID, WATCH))
                .expectError(CartItemNotFoundException.class)
                .verify();
    }

    @Test
    void removingFromAMissingCartFails() {
        stored.set(null);
        givenTransactionsApplyToStoredCart();

        StepVerifier.create(cartService.removeItem(USER_ID, WATCH))
                .expectError(CartItemNotFoundException.class)
                .verify();
    }

    @Test
    void clearDeletesTheCart() {
        when(cartRepository.deleteByUserId(USER_ID)).thenReturn(Mono.empty());

        StepVerifier.create(cartService.clear(USER_ID)).verifyComplete();

        verify(cartRepository).deleteByUserId(USER_ID);
    }

    @Test
    void rawCartOfAMissingCartHasNoItems() {
        givenStoredCart(null);

        StepVerifier.create(cartService.getRaw(USER_ID))
                .assertNext(dto -> {
                    assertThat(dto.userId()).isEqualTo(USER_ID);
                    assertThat(dto.items()).isEmpty();
                })
                .verifyComplete();
    }

    @Test
    void rawCartListsLinesByAddedAt() {
        givenStoredCart(new Cart(USER_ID, List.of(
                CartItem.newLine(WATCH, 5, NOW),
                line(AIRDOPES, 2)), CartFixtures.CREATED, NOW));

        StepVerifier.create(cartService.getRaw(USER_ID))
                .assertNext(dto -> assertThat(dto.items())
                        .extracting(CartLineDto::productId)
                        .containsExactly(AIRDOPES, WATCH))
                .verifyComplete();
    }

    private void givenStoredCart(Cart cart) {
        stored.set(cart);
        when(cartRepository.findByUserId(USER_ID)).thenReturn(Mono.justOrEmpty(cart));
    }

    private void givenProducts(ProductSnapshotDto... products) {
        when(productClient.findByIds(anyCollection())).thenReturn(Flux.just(products));
    }

    private void givenStock(AvailabilityDto... availability) {
        when(inventoryClient.availability(anyCollection())).thenReturn(Flux.just(availability));
    }

    private void givenTransactionsApplyToStoredCart() {
        when(cartRepository.update(eq(USER_ID), any())).thenAnswer(invocation -> {
            Function<Optional<Cart>, Cart> change = invocation.getArgument(1);
            return Mono.fromCallable(() -> {
                Cart updated = change.apply(Optional.ofNullable(stored.get()));
                stored.set(updated);
                return updated;
            });
        });
    }
}
