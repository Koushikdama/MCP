package com.shopmcp.cart.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.cart.client.InternalClientConfig;
import com.shopmcp.cart.config.WebSupportConfig;
import com.shopmcp.cart.dto.response.CartDto;
import com.shopmcp.cart.dto.response.CartLineDto;
import com.shopmcp.cart.security.SecurityConfig;
import com.shopmcp.cart.security.SecuritySupportConfig;
import com.shopmcp.cart.service.CartService;
import com.shopmcp.cart.service.CartViewService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = {CartController.class, InternalCartController.class})
@Import({SecurityConfig.class, WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class})
class InternalCartControllerTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String PRODUCT_ID = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";

    @Autowired
    private WebTestClient webTestClient;
    @MockitoBean
    private CartService cartService;
    @MockitoBean
    private CartViewService cartViewService;

    @Test
    void rawCartReturnsLines() {
        when(cartService.getRaw(USER_ID)).thenReturn(Mono.just(new CartDto(USER_ID,
                List.of(new CartLineDto(PRODUCT_ID, 2, Instant.parse("2026-10-14T08:55:12Z"))))));

        webTestClient.get().uri("/internal/carts/{userId}", USER_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(USER_ID)
                .jsonPath("$.items[0].productId").isEqualTo(PRODUCT_ID)
                .jsonPath("$.items[0].quantity").isEqualTo(2)
                .jsonPath("$.items[0].addedAt").isEqualTo("2026-10-14T08:55:12Z");
    }

    @Test
    void emptyRawCartHasAnEmptyItemsArray() {
        when(cartService.getRaw(USER_ID)).thenReturn(Mono.just(new CartDto(USER_ID, List.of())));

        webTestClient.get().uri("/internal/carts/{userId}", USER_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items").isArray()
                .jsonPath("$.items").isEmpty();
    }

    @Test
    void rawCartRejectsANonUuidUserId() {
        webTestClient.get().uri("/internal/carts/{userId}", "not-a-uuid")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void clearReturnsNoContent() {
        when(cartService.clear(USER_ID)).thenReturn(Mono.empty());

        webTestClient.delete().uri("/internal/carts/{userId}", USER_ID)
                .exchange()
                .expectStatus().isNoContent();

        verify(cartService).clear(USER_ID);
    }

    @Test
    void clearRejectsANonUuidUserId() {
        webTestClient.delete().uri("/internal/carts/{userId}", "x")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }
}
