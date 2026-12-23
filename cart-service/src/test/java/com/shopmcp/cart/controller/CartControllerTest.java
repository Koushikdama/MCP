package com.shopmcp.cart.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.cart.client.InternalClientConfig;
import com.shopmcp.cart.config.WebSupportConfig;
import com.shopmcp.cart.dto.request.AddCartItemRequest;
import com.shopmcp.cart.dto.response.CartItemIssue;
import com.shopmcp.cart.dto.response.CartItemResponse;
import com.shopmcp.cart.dto.response.CartResponse;
import com.shopmcp.cart.dto.response.UnavailableItemDto;
import com.shopmcp.cart.exception.CartItemNotFoundException;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import com.shopmcp.cart.exception.InsufficientStockException;
import com.shopmcp.cart.mapper.CartViewAssembler;
import com.shopmcp.cart.security.GatewayHeaders;
import com.shopmcp.cart.security.GatewayUserHeaders;
import com.shopmcp.cart.security.SecurityConfig;
import com.shopmcp.cart.security.SecuritySupportConfig;
import com.shopmcp.cart.service.CartService;
import com.shopmcp.cart.service.CartViewService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = {CartController.class, InternalCartController.class})
@Import({SecurityConfig.class, WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class})
class CartControllerTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String PRODUCT_ID = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";

    @Autowired
    private WebTestClient webTestClient;
    @MockitoBean
    private CartService cartService;
    @MockitoBean
    private CartViewService cartViewService;

    @Test
    void cartRequiresAGatewayUser() {
        webTestClient.get().uri("/api/cart")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void addRequiresAGatewayUser() {
        webTestClient.post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AddCartItemRequest(PRODUCT_ID, 1))
                .exchange()
                .expectStatus().isUnauthorized();

        verify(cartService, never()).addItem(anyString(), any());
    }

    @Test
    void getReturnsTheEnrichedCartOfTheGatewayUser() {
        when(cartViewService.view(USER_ID)).thenReturn(Mono.just(sampleCart()));

        user().get().uri("/api/cart")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items[0].productId").isEqualTo(PRODUCT_ID)
                .jsonPath("$.items[0].unitPrice").isEqualTo(1299.00)
                .jsonPath("$.items[0].issues").isArray()
                .jsonPath("$.items[0].availableQuantity").doesNotExist()
                .jsonPath("$.itemCount").isEqualTo(1)
                .jsonPath("$.subtotal").isEqualTo(2598.00)
                .jsonPath("$.hasIssues").isEqualTo(false)
                .jsonPath("$.currency").isEqualTo("INR")
                .jsonPath("$.updatedAt").isEqualTo("2026-10-14T09:20:41.250Z");
    }

    @Test
    void emptyCartOmitsUpdatedAt() {
        when(cartViewService.view(USER_ID)).thenReturn(Mono.just(CartViewAssembler.empty()));

        user().get().uri("/api/cart")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items").isEmpty()
                .jsonPath("$.subtotal").isEqualTo(0.0)
                .jsonPath("$.updatedAt").doesNotExist();
    }

    @Test
    void addReturnsTheWholeCartWithOk() {
        when(cartService.addItem(eq(USER_ID), any())).thenReturn(Mono.empty());
        when(cartViewService.view(USER_ID)).thenReturn(Mono.just(sampleCart()));

        user().post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AddCartItemRequest(PRODUCT_ID, 2))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.items[0].quantity").isEqualTo(2);

        verify(cartService).addItem(USER_ID, new AddCartItemRequest(PRODUCT_ID, 2));
    }

    @Test
    void quantityAboveTenIsAValidationError() {
        user().post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productId\":\"" + PRODUCT_ID + "\",\"quantity\":12}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("quantity");
    }

    @Test
    void productIdMustBeAUuid() {
        user().post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productId\":\"not-a-uuid\",\"quantity\":1}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("productId");
    }

    @Test
    void missingQuantityIsAValidationError() {
        user().post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productId\":\"" + PRODUCT_ID + "\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void unreadableJsonIsMalformed() {
        user().post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productId\":")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void insufficientStockCarriesUnavailableItems() {
        when(cartService.addItem(eq(USER_ID), any())).thenReturn(Mono.error(new InsufficientStockException(
                "Noise ColorFit Pulse 2", new UnavailableItemDto(PRODUCT_ID, 6, 3))));

        user().post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AddCartItemRequest(PRODUCT_ID, 1))
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.code").isEqualTo("INSUFFICIENT_STOCK")
                .jsonPath("$.type").isEqualTo("https://shopmcp.dev/errors/insufficient-stock")
                .jsonPath("$.unavailableItems[0].requested").isEqualTo(6)
                .jsonPath("$.unavailableItems[0].available").isEqualTo(3);
    }

    @Test
    void productServiceDownIsServiceUnavailableWithRetryAfter() {
        when(cartViewService.view(USER_ID))
                .thenReturn(Mono.error(new DownstreamUnavailableException("product-service", null)));

        user().get().uri("/api/cart")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().valueEquals("Retry-After", "30")
                .expectBody().jsonPath("$.code").isEqualTo("DOWNSTREAM_UNAVAILABLE");
    }

    @Test
    void patchSetsTheQuantity() {
        when(cartService.updateItem(USER_ID, PRODUCT_ID, 3)).thenReturn(Mono.empty());
        when(cartViewService.view(USER_ID)).thenReturn(Mono.just(sampleCart()));

        user().patch().uri("/api/cart/items/{productId}", PRODUCT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"quantity\":3}")
                .exchange()
                .expectStatus().isOk();

        verify(cartService).updateItem(USER_ID, PRODUCT_ID, 3);
    }

    @Test
    void patchRejectsZeroQuantity() {
        user().patch().uri("/api/cart/items/{productId}", PRODUCT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"quantity\":0}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void patchRejectsANonUuidPath() {
        user().patch().uri("/api/cart/items/{productId}", "abc")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"quantity\":2}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void deleteLineReturnsNoContent() {
        when(cartService.removeItem(USER_ID, PRODUCT_ID)).thenReturn(Mono.empty());

        user().delete().uri("/api/cart/items/{productId}", PRODUCT_ID)
                .exchange()
                .expectStatus().isNoContent()
                .expectBody().isEmpty();
    }

    @Test
    void deleteMissingLineIsNotFound() {
        when(cartService.removeItem(USER_ID, PRODUCT_ID))
                .thenReturn(Mono.error(new CartItemNotFoundException(PRODUCT_ID)));

        user().delete().uri("/api/cart/items/{productId}", PRODUCT_ID)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("CART_ITEM_NOT_FOUND");
    }

    @Test
    void deleteLineRejectsANonUuidPath() {
        user().delete().uri("/api/cart/items/{productId}", "abc")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void clearReturnsNoContent() {
        when(cartService.clear(USER_ID)).thenReturn(Mono.empty());

        user().delete().uri("/api/cart")
                .exchange()
                .expectStatus().isNoContent();

        verify(cartService).clear(USER_ID);
    }

    @Test
    void clearRequiresAGatewayUser() {
        webTestClient.delete().uri("/api/cart")
                .exchange()
                .expectStatus().isUnauthorized();

        verify(cartService, never()).clear(anyString());
    }

    @Test
    void blankUserIdHeaderIsAnonymous() {
        webTestClient.get().uri("/api/cart")
                .header(GatewayHeaders.USER_ID, " ")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    private WebTestClient user() {
        return GatewayUserHeaders.asUser(webTestClient, USER_ID);
    }

    private static CartResponse sampleCart() {
        CartItemResponse line = new CartItemResponse(PRODUCT_ID, "boAt Airdopes 141", "SE-BOAT-AD141",
                "https://img/1", new BigDecimal("1299.00"), "INR", 2, new BigDecimal("2598.00"), true, null, null,
                List.<CartItemIssue>of());
        return new CartResponse(List.of(line), 1, 2, new BigDecimal("2598.00"), "INR", false,
                Instant.parse("2026-10-14T09:20:41.250Z"));
    }
}
