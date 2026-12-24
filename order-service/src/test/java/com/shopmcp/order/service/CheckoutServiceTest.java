package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.order.client.CartClient;
import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.ProductClient;
import com.shopmcp.order.client.UserClient;
import com.shopmcp.order.client.dto.AddressDto;
import com.shopmcp.order.client.dto.CartDto;
import com.shopmcp.order.client.dto.CartLineDto;
import com.shopmcp.order.client.dto.ProductSnapshotDto;
import com.shopmcp.order.client.dto.ReservationDto;
import com.shopmcp.order.client.dto.UnavailableStockDto;
import com.shopmcp.order.dto.request.CheckoutRequest;
import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.dto.response.UnavailableItemResponse;
import com.shopmcp.order.dto.response.UnpurchasableItemResponse;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.entity.CouponType;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.CartEmptyException;
import com.shopmcp.order.exception.CouponNotApplicableException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.InsufficientStockException;
import com.shopmcp.order.exception.ProductNotPurchasableException;
import com.shopmcp.order.exception.StockUnavailableException;
import com.shopmcp.order.mapper.CouponMapper;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.CouponRepository;
import com.shopmcp.order.support.IdempotencyStubs;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class CheckoutServiceTest {

    private static final CheckoutRequest REQUEST = new CheckoutRequest(TestData.ADDRESS_ID, "Please call", null);
    private static final Instant RESERVATION_EXPIRES = TestData.NOW.plus(Duration.ofMinutes(15)).plusMillis(277);

    private final CartClient cartClient = mock(CartClient.class);
    private final UserClient userClient = mock(UserClient.class);
    private final ProductClient productClient = mock(ProductClient.class);
    private final InventoryClient inventoryClient = mock(InventoryClient.class);
    private final StoreContextService storeContextService = mock(StoreContextService.class);
    private final CouponRepository couponRepository = mock(CouponRepository.class);
    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private final OrderStore store = new OrderStore();
    private final IdempotencyStubs idempotency = new IdempotencyStubs();
    private CheckoutService service;

    @BeforeEach
    void setUp() {
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(storeContextService.findOwnStoreId(TestData.USER_ID)).thenReturn(Mono.just(Optional.empty()));
        when(cartClient.clearCart(anyString())).thenReturn(Mono.empty());
        when(userClient.getAddress(TestData.USER_ID, TestData.ADDRESS_ID)).thenReturn(Mono.just(address()));
        service = new CheckoutService(idempotency.service(), cartClient, userClient, productClient, inventoryClient,
                storeContextService, new CouponService(couponRepository, new CouponMapper(), TestData.CLOCK),
                new PricingCalculator(TestData.orderProperties()), new OrderNumberGenerator(TestData.CLOCK),
                store.repository(), new OrderStateMachine(), new OrderNotifier(notificationClient),
                new OrderMapper(), TestData.orderProperties(), TestData.CLOCK);
    }

    @Test
    void createsPendingOrderWithSnapshotPricesAndReservation() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null), new CartLineDto(TestData.PRODUCT_B, 2, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true),
                product(TestData.PRODUCT_B, TestData.VENDOR_B, "674.00", true));
        when(inventoryClient.reserve(any())).thenReturn(Mono.just(new ReservationDto(TestData.RESERVATION_ID,
                null, "RESERVED", RESERVATION_EXPIRES, List.of())));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .assertNext(result -> {
                    assertThat(result.status()).isEqualTo(201);
                    assertThat(result.replayed()).isFalse();
                    OrderResponse body = (OrderResponse) result.body();
                    assertThat(body.status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
                    assertThat(body.subtotal()).isEqualByComparingTo("2647.00");
                    assertThat(body.shippingFee()).isEqualByComparingTo("0.00");
                    assertThat(body.totalAmount()).isEqualByComparingTo("2647.00");
                    assertThat(body.itemCount()).isEqualTo(3);
                    assertThat(body.orderNumber()).matches("^ORD-20261014-[0-9A-HJKMNP-TV-Z]{6}$");
                    assertThat(body.expiresAt()).isEqualTo(RESERVATION_EXPIRES);
                    assertThat(body.items()).extracting(item -> item.fulfilmentStatus())
                            .containsOnly(FulfilmentStatus.PENDING);
                    assertThat(body.shippingAddress().city()).isEqualTo("Bengaluru");
                    assertThat(result.resourceId()).isEqualTo(body.id());
                })
                .verifyComplete();

        Order stored = store.only();
        assertThat(stored.getReservationId()).isEqualTo(TestData.RESERVATION_ID);
        assertThat(stored.getItems()).extracting(item -> item.getUnitPrice().toPlainString())
                .containsExactly("1299.00", "674.00");
        verify(inventoryClient).reserve(argThat(request -> request.orderId().equals(stored.getId())
                && request.ttlMinutes() == 15 && request.items().size() == 2));
        verify(cartClient).clearCart(TestData.USER_ID);
        verify(notificationClient).send(argThat(notification -> "ORDER_PLACED".equals(notification.type())));
        assertThat(idempotency.records().values()).singleElement()
                .satisfies(record -> assertThat(record.responseStatus()).isEqualTo(201));
    }

    @Test
    void chargesShippingBelowTheFreeThreshold() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "240.00", true));
        when(inventoryClient.reserve(any())).thenReturn(Mono.just(new ReservationDto(TestData.RESERVATION_ID,
                null, "RESERVED", RESERVATION_EXPIRES, List.of())));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .assertNext(result -> {
                    OrderResponse body = (OrderResponse) result.body();
                    assertThat(body.shippingFee()).isEqualByComparingTo("49.00");
                    assertThat(body.totalAmount()).isEqualByComparingTo("289.00");
                })
                .verifyComplete();
    }

    @Test
    void couponLowersTheTotalAndIsSpreadOverTheItems() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null), new CartLineDto(TestData.PRODUCT_B, 2, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true),
                product(TestData.PRODUCT_B, TestData.VENDOR_B, "674.00", true));
        givenCoupon(0);
        when(inventoryClient.reserve(any())).thenReturn(Mono.just(new ReservationDto(TestData.RESERVATION_ID,
                null, "RESERVED", RESERVATION_EXPIRES, List.of())));

        StepVerifier.create(service.previewCoupon(TestData.user(TestData.USER_ID), "save10"))
                .assertNext(preview -> {
                    assertThat(preview.discount()).isEqualByComparingTo("264.70");
                    assertThat(preview.totalAmount()).isEqualByComparingTo("2382.30");
                })
                .verifyComplete();
        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY,
                        new CheckoutRequest(TestData.ADDRESS_ID, null, "save10")))
                .assertNext(result -> {
                    OrderResponse body = (OrderResponse) result.body();
                    assertThat(body.couponCode()).isEqualTo("SAVE10");
                    assertThat(body.subtotal()).isEqualByComparingTo("2647.00");
                    assertThat(body.discount()).isEqualByComparingTo("264.70");
                    assertThat(body.totalAmount()).isEqualByComparingTo("2382.30");
                    assertThat(body.items()).extracting(item -> item.discount().toPlainString())
                            .containsExactly("129.90", "134.80");
                })
                .verifyComplete();
    }

    @Test
    void usedCouponStopsTheCheckout() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true));
        givenCoupon(1);

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY,
                        new CheckoutRequest(TestData.ADDRESS_ID, null, "SAVE10")))
                .expectErrorSatisfies(error -> assertThat(((CouponNotApplicableException) error).getProperties())
                        .containsEntry("reason", "ALREADY_USED"))
                .verify();
        assertThat(store.size()).isZero();
    }

    private void givenCoupon(long usedByCustomer) {
        when(couponRepository.findByCode("SAVE10")).thenReturn(Mono.just(new Coupon("SAVE10", "10 percent off",
                CouponType.PERCENT, new BigDecimal("10.00"), null, null, null, TestData.NOW.plusSeconds(60), null, 1,
                true, usedByCustomer, TestData.ADMIN_ID, TestData.NOW, TestData.NOW)));
        when(couponRepository.countUses("SAVE10", TestData.USER_ID)).thenReturn(Mono.just(usedByCustomer));
    }

    @Test
    void emptyCartIsRejectedAndTheClaimIsAbandoned() {
        when(cartClient.getCart(TestData.USER_ID)).thenReturn(Mono.just(new CartDto(TestData.USER_ID, List.of())));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .expectError(CartEmptyException.class)
                .verify();

        assertThat(store.size()).isZero();
        assertThat(idempotency.records()).isEmpty();
        verify(productClient, never()).findByIds(anyList());
    }

    @Test
    void outOfStockCancelsTheOrderAndReportsProductNames() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null), new CartLineDto(TestData.PRODUCT_B, 2, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true),
                product(TestData.PRODUCT_B, TestData.VENDOR_B, "674.00", true));
        when(inventoryClient.reserve(any())).thenReturn(Mono.error(new StockUnavailableException(
                List.of(new UnavailableStockDto(TestData.PRODUCT_B, 2, 1)))));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(InsufficientStockException.class)
                            .hasMessage("Only 1 unit(s) of 'Milton Thermosteel Flask 1000 ml' are available.");
                    InsufficientStockException stock = (InsufficientStockException) error;
                    assertThat(stock.getProperties()).containsEntry("orderId", store.only().getId());
                    assertThat(stock.getProperties().get("unavailableItems")).isEqualTo(List.of(
                            new UnavailableItemResponse(TestData.PRODUCT_B, "Milton Thermosteel Flask 1000 ml", 2, 1)));
                })
                .verify();

        Order cancelled = store.only();
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(CancellationReason.OUT_OF_STOCK);
        assertThat(cancelled.getItems()).extracting(item -> item.getFulfilmentStatus())
                .containsOnly(FulfilmentStatus.CANCELLED);
        assertThat(idempotency.records()).isEmpty();
        verify(cartClient, never()).clearCart(anyString());
    }

    @Test
    void vendorCannotOrderProductsOfTheirOwnStore() {
        when(storeContextService.findOwnStoreId(TestData.USER_ID))
                .thenReturn(Mono.just(Optional.of(TestData.VENDOR_A)));
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null), new CartLineDto(TestData.PRODUCT_B, 2, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true),
                product(TestData.PRODUCT_B, TestData.VENDOR_B, "674.00", true));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .expectErrorSatisfies(error -> assertThat(((ProductNotPurchasableException) error).getProperties()
                        .get("unpurchasableItems")).isEqualTo(List.of(
                                new UnpurchasableItemResponse(TestData.PRODUCT_A, "OWN_PRODUCT"))))
                .verify();

        assertThat(store.size()).isZero();
        verify(inventoryClient, never()).reserve(any());
    }

    @Test
    void unpurchasableOrMissingProductsAreListed() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null), new CartLineDto(TestData.PRODUCT_B, 2, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", false));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(ProductNotPurchasableException.class);
                    assertThat(((ProductNotPurchasableException) error).getProperties().get("unpurchasableItems"))
                            .isEqualTo(List.of(
                                    new UnpurchasableItemResponse(TestData.PRODUCT_A, "NOT_PURCHASABLE"),
                                    new UnpurchasableItemResponse(TestData.PRODUCT_B, "NOT_FOUND")));
                })
                .verify();

        assertThat(store.size()).isZero();
        assertThat(idempotency.records()).isEmpty();
        verify(inventoryClient, never()).reserve(any());
    }

    @Test
    void inventoryOutageCancelsTheOrderWithoutReason() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true));
        when(inventoryClient.reserve(any())).thenReturn(Mono.error(
                new DownstreamUnavailableException("inventory-service", new IllegalStateException("down"))));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        Order cancelled = store.only();
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isNull();
        assertThat(cancelled.getStatusHistory().getLast().reason()).isEqualTo("INVENTORY_UNAVAILABLE");
        assertThat(idempotency.records()).isEmpty();
    }

    @Test
    void sameKeyAndBodyReplaysTheStoredOrder() {
        givenCart(new CartLineDto(TestData.PRODUCT_A, 1, null));
        givenProducts(product(TestData.PRODUCT_A, TestData.VENDOR_A, "1299.00", true));
        when(inventoryClient.reserve(any())).thenReturn(Mono.just(new ReservationDto(TestData.RESERVATION_ID,
                null, "RESERVED", RESERVATION_EXPIRES, List.of())));

        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .expectNextCount(1)
                .verifyComplete();
        StepVerifier.create(service.checkout(TestData.user(TestData.USER_ID), TestData.IDEMPOTENCY_KEY, REQUEST))
                .assertNext(result -> {
                    assertThat(result.replayed()).isTrue();
                    assertThat(result.status()).isEqualTo(201);
                    assertThat(result.resourceId()).isEqualTo(store.only().getId());
                })
                .verifyComplete();

        assertThat(store.size()).isEqualTo(1);
        verify(inventoryClient).reserve(any());
        verify(cartClient).getCart(eq(TestData.USER_ID));
    }

    private void givenCart(CartLineDto... lines) {
        when(cartClient.getCart(TestData.USER_ID)).thenReturn(Mono.just(new CartDto(TestData.USER_ID, List.of(lines))));
    }

    private void givenProducts(ProductSnapshotDto... products) {
        when(productClient.findByIds(anyList())).thenReturn(Mono.just(List.of(products)));
    }

    private static ProductSnapshotDto product(String id, String vendorId, String price, boolean purchasable) {
        String name = id.equals(TestData.PRODUCT_A) ? "boAt Airdopes 141" : "Milton Thermosteel Flask 1000 ml";
        return new ProductSnapshotDto(id, vendorId, "SKU-" + id.substring(0, 4), name, new BigDecimal(price), "INR",
                "ACTIVE", purchasable, "https://images.example/" + id + ".jpg");
    }

    private static AddressDto address() {
        return new AddressDto(TestData.ADDRESS_ID, "Asha Rao", "+919876543210", "12 MG Road", "Apt 4B", "Bengaluru",
                "Karnataka", "560001", "IN");
    }
}
