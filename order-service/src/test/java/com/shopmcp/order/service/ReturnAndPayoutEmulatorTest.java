package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.PaymentDto;
import com.shopmcp.order.client.dto.RefundRequest;
import com.shopmcp.order.client.dto.StockReturnResultDto;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.dto.request.AcceptReturnRequest;
import com.shopmcp.order.dto.request.CreatePayoutRequest;
import com.shopmcp.order.dto.request.CreateReturnRequest;
import com.shopmcp.order.dto.response.BalanceResponse;
import com.shopmcp.order.dto.response.PayoutResponse;
import com.shopmcp.order.dto.response.ReturnResponse;
import com.shopmcp.order.entity.EarningStatus;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.entity.ReturnReason;
import com.shopmcp.order.entity.ReturnStatus;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.InvalidReturnStateException;
import com.shopmcp.order.exception.NothingToPayException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.OwnReturnDecisionException;
import com.shopmcp.order.exception.OwnStorePayoutException;
import com.shopmcp.order.exception.PayoutNotFoundException;
import com.shopmcp.order.exception.ReturnNotAllowedException;
import com.shopmcp.order.exception.ReturnNotFoundException;
import com.shopmcp.order.exception.ShopException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.exception.VendorNotActiveException;
import com.shopmcp.order.mapper.PayoutMapper;
import com.shopmcp.order.mapper.ReturnMapper;
import com.shopmcp.order.repository.FulfilmentDocumentMapper;
import com.shopmcp.order.repository.OrderDocumentMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.PayoutRepository;
import com.shopmcp.order.repository.ReturnRepository;
import com.shopmcp.order.scheduler.ReturnRecoveryJob;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.MutableClock;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class ReturnAndPayoutEmulatorTest {

    private static final AcceptReturnRequest ACCEPT = new AcceptReturnRequest(null, null);
    private static Firestore firestore;
    private static OrderRepository orders;
    private static PayoutRepository payouts;
    private static ReturnRepository returnRepository;

    private final String customerId = Ids.newId();
    private final String storeA = Ids.newId();
    private final String storeB = Ids.newId();
    private final CurrentUser customer = TestData.user(customerId);
    private final CurrentUser ownerA = TestData.vendorUser(Ids.newId());
    private final CurrentUser ownerB = TestData.vendorUser(Ids.newId());
    private final CurrentUser admin = TestData.staff("orders:manage", "orders:read", "payouts:read",
            "payouts:manage");
    private final MutableClock clock = new MutableClock(TestData.NOW);
    private final PaymentClient paymentClient = mock(PaymentClient.class);
    private final InventoryClient inventoryClient = mock(InventoryClient.class);
    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private final StoreContextService stores = mock(StoreContextService.class);
    private final VendorClient vendorClient = mock(VendorClient.class);
    private ReturnService returns;
    private PayoutService payoutService;
    private Order order;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        orders = new OrderRepository(firestore, new OrderDocumentMapper(), new FulfilmentDocumentMapper());
        payouts = new PayoutRepository(firestore);
        returnRepository = new ReturnRepository(firestore, orders);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void setUp() {
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(stores.findOwnStoreId(anyString())).thenReturn(Mono.just(Optional.empty()));
        when(stores.requireOwnStoreId(anyString())).thenReturn(Mono.error(new VendorNotActiveException()));
        givenStore(ownerA, storeA);
        givenStore(ownerB, storeB);
        when(paymentClient.refund(anyString(), any())).thenReturn(Mono.just(payment(PaymentStatusSnapshot.SUCCEEDED)));
        when(inventoryClient.returnStock(any())).thenReturn(Mono.just(new StockReturnResultDto("order", 1)));
        returns = new ReturnService(returnRepository, stores, paymentClient, inventoryClient,
                new ReturnNotifier(notificationClient), new ReturnMapper(),
                new OrderMetrics(new SimpleMeterRegistry()), TestData.orderProperties(), clock);
        payoutService = new PayoutService(payouts, stores, vendorClient, notificationClient, new PayoutMapper(),
                TestData.orderProperties(), clock);
        Order shipped = TestData.shippedOrder(customerId);
        shipped.getItems().get(0).setVendorId(storeA);
        shipped.getItems().get(1).setVendorId(storeB);
        shipped.getItems().get(1).setDiscount(new BigDecimal("100.01"));
        orders.insert(shipped).block();
        order = deliver(shipped);
    }

    @Test
    void deliveryCreatesEarningsMinusCommission() {
        BalanceResponse balance = payoutService.ownBalance(ownerA).block();

        assertThat(balance.owedNow()).isEqualByComparingTo("0.00");
        assertThat(balance.pending()).isEqualByComparingTo("1169.10");
        assertThat(balance.commissionTotal()).isEqualByComparingTo("129.90");
    }

    @Test
    void partialReturnsRefundExactlyWhatWasPaid() {
        ReturnResponse first = returns.accept(ownerB, request(1, 1).id(), ACCEPT).block();
        ReturnResponse second = returns.accept(ownerB, request(1, 1).id(), ACCEPT).block();

        assertThat(first.status()).isEqualTo(ReturnStatus.COMPLETED);
        assertThat(first.refundAmount().add(second.refundAmount())).isEqualByComparingTo("1247.99");
        OrderItem item = orders.findById(order.getId()).block().getItems().get(1);
        assertThat(item.getReturnedQuantity()).isEqualTo(2);
        assertThat(item.getFulfilmentStatus()).isEqualTo(FulfilmentStatus.RETURNED);
        BalanceResponse balance = payoutService.ownBalance(ownerB).block();
        assertThat(balance.pending()).isEqualByComparingTo("0.00");
        assertThat(balance.commissionTotal()).isEqualByComparingTo("0.00");
        assertRefused(1, 1);
        verify(inventoryClient, times(2)).returnStock(any());
    }

    @Test
    void requestsOutsideTheRulesAreRefused() {
        assertRefused(1, 3);
        request(0, 1);
        assertRefused(0, 1);
        StepVerifier.create(returns.request(TestData.user(Ids.newId()), body(1, 1)))
                .expectError(OrderNotFoundException.class).verify();
        clock.advance(Duration.ofDays(7));
        assertRefused(1, 1);
    }

    @Test
    void onlyOneOfTwoSimultaneousRequestsIsOpened() {
        Long opened = Flux.range(0, 4)
                .flatMap(index -> returns.request(customer, body(1, 1)).thenReturn(1)
                        .onErrorResume(ReturnNotAllowedException.class, error -> Mono.empty()))
                .count().block(Duration.ofSeconds(60));

        assertThat(opened).isEqualTo(1);
    }

    @Test
    void onlyTheRightPeopleSeeAndDecideAReturn() {
        String id = request(0, 1).id();

        StepVerifier.create(returns.accept(ownerB, id, ACCEPT)).expectError(ReturnNotFoundException.class).verify();
        StepVerifier.create(returns.get(ownerB, id)).expectError(ReturnNotFoundException.class).verify();
        StepVerifier.create(returns.accept(customer, id, ACCEPT)).expectError(ReturnNotFoundException.class).verify();
        StepVerifier.create(returns.cancel(ownerA, id)).expectError(ReturnNotFoundException.class).verify();
        CurrentUser customerWhoIsAdmin = new CurrentUser(customerId, "a@example.com", "A", Set.of("ADMIN"),
                Set.of("orders:manage"));
        StepVerifier.create(returns.accept(customerWhoIsAdmin, id, ACCEPT))
                .expectError(OwnReturnDecisionException.class).verify();
        StepVerifier.create(returns.list(customer, ReturnScope.ALL, null, null, PageQuery.of(0, 20)))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error).getCode()).isEqualTo("FORBIDDEN"))
                .verify();
        assertThat(returns.get(ownerA, id).block().userId()).isNull();
        assertThat(returns.get(admin, id).block().userId()).isEqualTo(customerId);
        assertThat(returns.list(ownerA, ReturnScope.MY_STORE, null, ReturnStatus.REQUESTED, PageQuery.of(0, 20))
                .block().totalElements()).isEqualTo(1);
        assertThat(returns.list(ownerB, ReturnScope.MY_STORE, null, null, PageQuery.of(0, 20))
                .block().totalElements()).isZero();
        assertThat(returns.accept(admin, id, ACCEPT).block().status()).isEqualTo(ReturnStatus.COMPLETED);
        verify(paymentClient).refund(anyString(), any());
    }

    @Test
    void rejectedAndWithdrawnReturnsCanBeRequestedAgain() {
        String first = request(0, 1).id();
        assertThat(returns.reject(ownerA, first, "Not damaged").block().status()).isEqualTo(ReturnStatus.REJECTED);
        String second = request(0, 1).id();
        assertThat(returns.cancel(customer, second).block().status()).isEqualTo(ReturnStatus.CANCELLED);
        String third = request(0, 1).id();

        StepVerifier.create(returns.accept(ownerA, first, ACCEPT))
                .expectError(InvalidReturnStateException.class).verify();
        assertThat(returns.get(customer, third).block().status()).isEqualTo(ReturnStatus.REQUESTED);
        verify(paymentClient, never()).refund(anyString(), any());
    }

    @Test
    void interruptedAcceptanceIsFinishedWithTheSameRefundKey() {
        String id = request(0, 1).id();
        when(paymentClient.refund(anyString(), any()))
                .thenReturn(Mono.error(new DownstreamUnavailableException("payment-service", null)))
                .thenReturn(Mono.just(payment(PaymentStatusSnapshot.REFUNDED)));

        StepVerifier.create(returns.accept(ownerA, id, new AcceptReturnRequest(false, null)))
                .expectError(DownstreamUnavailableException.class).verify();
        assertThat(returns.get(customer, id).block().status()).isEqualTo(ReturnStatus.ACCEPTED);
        StepVerifier.create(returns.cancel(customer, id)).expectError(InvalidReturnStateException.class).verify();
        clock.advance(Duration.ofMinutes(5));
        new ReturnRecoveryJob(returnRepository, returns, TestData.orderProperties(), clock).run().block();

        assertThat(returns.get(customer, id).block().status()).isEqualTo(ReturnStatus.COMPLETED);
        assertThat(orders.findById(order.getId()).block().getPaymentStatus())
                .isEqualTo(PaymentStatusSnapshot.REFUNDED);
        ArgumentCaptor<RefundRequest> refunds = ArgumentCaptor.forClass(RefundRequest.class);
        verify(paymentClient, times(2)).refund(anyString(), refunds.capture());
        assertThat(refunds.getAllValues()).extracting(RefundRequest::idempotencyKey)
                .containsOnly("refund:return:" + id);
        verify(inventoryClient, never()).returnStock(any());
    }

    @Test
    void payoutPaysOnceAfterTheReturnPeriodAndNeverForOpenReturns() {
        CreatePayoutRequest forA = new CreatePayoutRequest(storeA, "UTR-1", null);
        StepVerifier.create(payoutService.pay(admin, forA)).expectError(NothingToPayException.class).verify();
        String openReturn = request(1, 1).id();
        clock.advance(Duration.ofDays(7));

        List<PayoutResponse> paid = Flux.range(0, 4)
                .flatMap(index -> payoutService.pay(admin, forA)
                        .onErrorResume(NothingToPayException.class, error -> Mono.empty()))
                .collectList().block(Duration.ofSeconds(60));
        assertThat(paid).singleElement().satisfies(payout -> {
            assertThat(payout.amount()).isEqualByComparingTo("1169.10");
            assertThat(payout.commission()).isEqualByComparingTo("129.90");
        });
        BalanceResponse balance = payoutService.ownBalance(ownerA).block();
        assertThat(balance.paidOut()).isEqualByComparingTo("1169.10");
        assertThat(balance.owedNow()).isEqualByComparingTo("0.00");

        CreatePayoutRequest forB = new CreatePayoutRequest(storeB, "UTR-2", null);
        StepVerifier.create(payoutService.pay(admin, forB)).expectError(NothingToPayException.class).verify();
        returns.accept(ownerB, openReturn, ACCEPT).block();
        assertThat(payoutService.pay(admin, forB).block().amount()).isEqualByComparingTo("606.60");
    }

    @Test
    void itemsAlreadyPaidOutCannotBeReturned() {
        clock.advance(Duration.ofDays(7));
        payoutService.pay(admin, new CreatePayoutRequest(storeA, "UTR-5", null)).block();
        clock.advance(Duration.ofDays(-1));

        assertRefused(0, 1);
        assertThat(request(1, 1).status()).isEqualTo(ReturnStatus.REQUESTED);
    }

    @Test
    void payoutsAreVisibleToTheirStoreOnlyAndNotPayableByTheOwner() {
        clock.advance(Duration.ofDays(7));
        when(stores.findOwnStoreId(admin.userId())).thenReturn(Mono.just(Optional.of(storeB)));
        StepVerifier.create(payoutService.pay(admin, new CreatePayoutRequest(storeB, "UTR-3", null)))
                .expectError(OwnStorePayoutException.class).verify();
        String payoutId = payoutService.pay(admin, new CreatePayoutRequest(storeA, "UTR-4", null)).block().id();

        assertThat(payoutService.get(ownerA, payoutId).block().paidBy()).isNull();
        StepVerifier.create(payoutService.get(ownerB, payoutId)).expectError(PayoutNotFoundException.class).verify();
        StepVerifier.create(payoutService.payouts(ownerA, storeB, PageQuery.of(0, 20)))
                .expectError(ValidationException.class).verify();
        assertThat(payoutService.earnings(ownerA, null, EarningStatus.PAID, PageQuery.of(0, 20)).block().content())
                .singleElement().satisfies(earning -> assertThat(earning.payoutId()).isEqualTo(payoutId));
        when(vendorClient.findByIds(any())).thenReturn(Mono.just(List.of(
                new VendorSummaryDto(storeA, ownerA.userId(), "Store A", "APPROVED"))));
        assertThat(payoutService.balances(PageQuery.of(0, 100)).block().content())
                .anySatisfy(balance -> assertThat(balance.storeName()).isEqualTo("Store A"));
    }

    private Order deliver(Order shipped) {
        return orders.update(shipped.getId(), current -> {
            current.getItems().forEach(item -> item.deliver(TestData.NOW));
            current.setDeliveredAt(TestData.NOW);
            current.setStatus(OrderStatus.DELIVERED);
        }, new EarningCalculator(TestData.orderProperties())::earningsOf).block();
    }

    private ReturnResponse request(int itemIndex, int quantity) {
        return returns.request(customer, body(itemIndex, quantity)).block();
    }

    private void assertRefused(int itemIndex, int quantity) {
        StepVerifier.create(returns.request(customer, body(itemIndex, quantity)))
                .expectError(ReturnNotAllowedException.class).verify();
    }

    private CreateReturnRequest body(int itemIndex, int quantity) {
        return new CreateReturnRequest(order.getId(), order.getItems().get(itemIndex).getId(), quantity,
                ReturnReason.DAMAGED, null);
    }

    private void givenStore(CurrentUser owner, String storeId) {
        when(stores.findOwnStoreId(owner.userId())).thenReturn(Mono.just(Optional.of(storeId)));
        when(stores.requireOwnStoreId(owner.userId())).thenReturn(Mono.just(storeId));
        when(stores.requireOwnStore(owner.userId())).thenReturn(Mono.just(new VendorSummaryDto(storeId,
                owner.userId(), "Store", "APPROVED")));
    }

    private static PaymentDto payment(PaymentStatusSnapshot status) {
        return new PaymentDto(TestData.PAYMENT_ID, "order", "user", BigDecimal.TEN, "INR", null, status, null, null,
                null, null);
    }
}
