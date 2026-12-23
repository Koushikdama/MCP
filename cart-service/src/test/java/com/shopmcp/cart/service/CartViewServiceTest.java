package com.shopmcp.cart.service;

import static com.shopmcp.cart.service.CartFixtures.AIRDOPES;
import static com.shopmcp.cart.service.CartFixtures.CREATED;
import static com.shopmcp.cart.service.CartFixtures.MIXER;
import static com.shopmcp.cart.service.CartFixtures.USER_ID;
import static com.shopmcp.cart.service.CartFixtures.WATCH;
import static com.shopmcp.cart.service.CartFixtures.cartWith;
import static com.shopmcp.cart.service.CartFixtures.line;
import static com.shopmcp.cart.service.CartFixtures.product;
import static com.shopmcp.cart.service.CartFixtures.stock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.cart.client.InventoryClient;
import com.shopmcp.cart.client.ProductClient;
import com.shopmcp.cart.dto.response.CartItemIssue;
import com.shopmcp.cart.dto.response.CartItemResponse;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import com.shopmcp.cart.exception.DownstreamTimeoutException;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import com.shopmcp.cart.mapper.CartViewAssembler;
import com.shopmcp.cart.repository.CartRepository;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class CartViewServiceTest {

    @Mock
    private CartRepository cartRepository;
    @Mock
    private ProductClient productClient;
    @Mock
    private InventoryClient inventoryClient;

    private CartViewService cartViewService;

    @BeforeEach
    void setUp() {
        cartViewService = new CartViewService(cartRepository, productClient, inventoryClient, new CartViewAssembler());
    }

    @Test
    void missingCartIsEmptyWithoutDownstreamCalls() {
        when(cartRepository.findByUserId(USER_ID)).thenReturn(Mono.empty());

        StepVerifier.create(cartViewService.view(USER_ID))
                .assertNext(cart -> {
                    assertThat(cart.items()).isEmpty();
                    assertThat(cart.subtotal()).isEqualByComparingTo("0.00");
                    assertThat(cart.subtotal().scale()).isEqualTo(2);
                    assertThat(cart.updatedAt()).isNull();
                    assertThat(cart.currency()).isEqualTo("INR");
                })
                .verifyComplete();

        verify(productClient, never()).findByIds(anyCollection());
    }

    @Test
    void cartWithoutLinesKeepsItsTimestamp() {
        when(cartRepository.findByUserId(USER_ID)).thenReturn(Mono.just(new Cart(USER_ID, List.of(), CREATED, CREATED)));

        StepVerifier.create(cartViewService.view(USER_ID))
                .assertNext(cart -> {
                    assertThat(cart.items()).isEmpty();
                    assertThat(cart.updatedAt()).isEqualTo(CREATED);
                })
                .verifyComplete();

        verify(productClient, never()).findByIds(anyCollection());
    }

    @Test
    void enrichedCartComputesIssuesAndSubtotalOfValidLines() {
        givenSampleCart();
        when(inventoryClient.availability(anyCollection()))
                .thenReturn(Flux.just(stock(AIRDOPES, 48), stock(MIXER, 20), stock(WATCH, 3)));

        StepVerifier.create(cartViewService.view(USER_ID))
                .assertNext(cart -> {
                    assertThat(cart.itemCount()).isEqualTo(3);
                    assertThat(cart.totalQuantity()).isEqualTo(8);
                    assertThat(cart.subtotal()).isEqualByComparingTo("6097.00");
                    assertThat(cart.hasIssues()).isTrue();
                    assertThat(cart.items().get(2).issues()).containsExactly(CartItemIssue.QUANTITY_EXCEEDS_STOCK);
                    assertThat(cart.items().get(2).availableQuantity()).isEqualTo(3);
                })
                .verifyComplete();
    }

    @Test
    void inventoryDownShowsUnknownStockAndNoStockIssues() {
        givenSampleCart();
        when(inventoryClient.availability(anyCollection()))
                .thenReturn(Flux.error(new DownstreamUnavailableException("inventory-service", null)));

        StepVerifier.create(cartViewService.view(USER_ID))
                .assertNext(cart -> {
                    assertThat(cart.items()).extracting(CartItemResponse::availableQuantity).containsOnlyNulls();
                    assertThat(cart.items()).extracting(CartItemResponse::inStock).containsOnlyNulls();
                    assertThat(cart.items()).allSatisfy(item -> assertThat(item.issues()).isEmpty());
                    assertThat(cart.subtotal()).isEqualByComparingTo("15092.00");
                    assertThat(cart.hasIssues()).isFalse();
                })
                .verifyComplete();
    }

    @Test
    void inventoryTimeoutAlsoDegrades() {
        givenSampleCart();
        when(inventoryClient.availability(anyCollection()))
                .thenReturn(Flux.error(new DownstreamTimeoutException("inventory-service", null)));

        StepVerifier.create(cartViewService.view(USER_ID))
                .assertNext(cart -> assertThat(cart.subtotal()).isEqualTo(new BigDecimal("15092.00")))
                .verifyComplete();
    }

    @Test
    void productServiceDownFailsTheRead() {
        when(cartRepository.findByUserId(USER_ID)).thenReturn(Mono.just(cartWith(line(AIRDOPES, 2))));
        when(productClient.findByIds(anyCollection()))
                .thenReturn(Flux.error(new DownstreamUnavailableException("product-service", null)));
        when(inventoryClient.availability(anyCollection())).thenReturn(Flux.just(stock(AIRDOPES, 48)));

        StepVerifier.create(cartViewService.view(USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    private void givenSampleCart() {
        Cart cart = new Cart(USER_ID, List.of(line(AIRDOPES, 2),
                CartItem.newLine(MIXER, 1, CREATED.plusSeconds(1)),
                CartItem.newLine(WATCH, 5, CREATED.plusSeconds(2))), CREATED, CREATED);
        when(cartRepository.findByUserId(USER_ID)).thenReturn(Mono.just(cart));
        when(productClient.findByIds(anyCollection())).thenReturn(Flux.just(
                product(AIRDOPES, "boAt Airdopes 141", "1299.00", true),
                product(MIXER, "Prestige Iris 750W Mixer Grinder", "3499.00", true),
                product(WATCH, "Noise ColorFit Pulse 2", "1799.00", true)));
    }
}
