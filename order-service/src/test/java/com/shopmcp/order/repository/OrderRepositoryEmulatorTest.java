package com.shopmcp.order.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.OrderNumberCollisionException;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class OrderRepositoryEmulatorTest {

    private static final PageQuery FIRST_PAGE = PageQuery.of(0, 20);

    private static Firestore firestore;
    private static OrderRepository repository;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        repository = new OrderRepository(firestore, new OrderDocumentMapper(), new FulfilmentDocumentMapper());
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void storesAndReadsAnOrder() {
        Order order = TestData.confirmedOrder(Ids.newId());

        StepVerifier.create(repository.insert(order).then(repository.findById(order.getId())))
                .assertNext(stored -> {
                    assertThat(stored.getOrderNumber()).isEqualTo(order.getOrderNumber());
                    assertThat(stored.getTotalAmount()).isEqualByComparingTo("2647.00");
                    assertThat(stored.getItems()).hasSize(2);
                    assertThat(stored.getItems().getFirst().getUnitPrice()).isEqualByComparingTo("1299.00");
                    assertThat(stored.getStatusHistory()).extracting(entry -> entry.toStatus())
                            .containsExactly(OrderStatus.PENDING_PAYMENT, OrderStatus.CONFIRMED);
                    assertThat(stored.getShippingAddress().city()).isEqualTo("Bengaluru");
                    assertThat(stored.getConfirmedAt()).isEqualTo(TestData.NOW);
                    assertThat(stored.vendorIds()).containsExactlyInAnyOrder(TestData.VENDOR_A, TestData.VENDOR_B);
                })
                .verifyComplete();
    }

    @Test
    void orderNumberIsUnique() {
        Order first = TestData.pendingOrder(Ids.newId());
        Order second = TestData.pendingOrder(Ids.newId());
        second.setOrderNumber(first.getOrderNumber());

        StepVerifier.create(repository.insert(first).then(repository.insert(second)))
                .expectError(OrderNumberCollisionException.class)
                .verify();
        StepVerifier.create(repository.findById(second.getId())).verifyComplete();
    }

    @Test
    void failedChangeKeepsItsTypeAndLeavesTheOrderUntouched() {
        Order order = TestData.pendingOrder(Ids.newId());
        repository.insert(order).as(StepVerifier::create).expectNextCount(1).verifyComplete();

        StepVerifier.create(repository.update(order.getId(), current -> {
                    current.setNote("changed");
                    throw new InvalidOrderStateException(current.getStatus(), "Not allowed.");
                }))
                .expectError(InvalidOrderStateException.class)
                .verify();
        StepVerifier.create(repository.findById(order.getId()))
                .assertNext(stored -> assertThat(stored.getNote()).isNull())
                .verifyComplete();
    }

    @Test
    void updateOfMissingOrderIsNotFound() {
        StepVerifier.create(repository.update(Ids.newId(), current -> current.setNote("x")))
                .expectError(OrderNotFoundException.class)
                .verify();
    }

    @Test
    void updateCommitsTheChange() {
        Order order = TestData.confirmedOrder(Ids.newId());
        String itemId = order.itemsOf(TestData.VENDOR_A).getFirst().getId();
        repository.insert(order).as(StepVerifier::create).expectNextCount(1).verifyComplete();

        StepVerifier.create(repository.update(order.getId(), current -> {
                    current.findItem(itemId).orElseThrow().ship("Delhivery", "DLV4839201776IN", TestData.NOW);
                    current.recordStatus(OrderStatus.PARTIALLY_SHIPPED, "Shipped", Actor.vendor(TestData.VENDOR_A_USER),
                            TestData.NOW);
                }).then(repository.findById(order.getId())))
                .assertNext(stored -> {
                    assertThat(stored.getStatus()).isEqualTo(OrderStatus.PARTIALLY_SHIPPED);
                    assertThat(stored.findItem(itemId).orElseThrow().getTrackingNumber()).isEqualTo("DLV4839201776IN");
                })
                .verifyComplete();
    }

    @Test
    void userQueriesSeeOnlyTheirOrders() {
        String userId = Ids.newId();
        Order cheap = order(userId, OrderStatus.PENDING_PAYMENT, "100.00", TestData.NOW.minusSeconds(30));
        Order expensive = order(userId, OrderStatus.PENDING_PAYMENT, "900.00", TestData.NOW.minusSeconds(20));
        Order confirmed = TestData.confirmedOrder(userId);
        Order foreign = TestData.pendingOrder(Ids.newId());
        insertAll(cheap, expensive, confirmed, foreign);

        StepVerifier.create(repository.findByUser(userId, null, OrderSort.NEWEST_FIRST, FIRST_PAGE)
                        .map(Order::getId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(confirmed.getId(), expensive.getId(), cheap.getId()))
                .verifyComplete();
        StepVerifier.create(repository.findByUser(userId, OrderStatus.PENDING_PAYMENT,
                        new OrderSort(OrderSortField.TOTAL_AMOUNT, false), FIRST_PAGE).map(Order::getId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(cheap.getId(), expensive.getId()))
                .verifyComplete();
        StepVerifier.create(repository.findByUser(userId, null, OrderSort.NEWEST_FIRST, PageQuery.of(1, 2))
                        .map(Order::getId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(cheap.getId()))
                .verifyComplete();
        StepVerifier.create(repository.countByUser(userId, OrderStatus.PENDING_PAYMENT))
                .expectNext(2L)
                .verifyComplete();
    }

    @Test
    void searchCombinesFiltersWithADateRangeAndAmountSort() {
        String userId = Ids.newId();
        Instant base = Instant.parse("2031-03-01T00:00:00Z");
        Order early = order(userId, OrderStatus.PENDING_PAYMENT, "500.00", base.minus(Duration.ofDays(2)));
        Order small = order(userId, OrderStatus.PENDING_PAYMENT, "120.00", base.plus(Duration.ofHours(1)));
        Order large = order(userId, OrderStatus.PENDING_PAYMENT, "870.00", base.plus(Duration.ofHours(2)));
        Order late = order(userId, OrderStatus.PENDING_PAYMENT, "50.00", base.plus(Duration.ofDays(3)));
        insertAll(early, small, large, late);
        OrderSearchCriteria criteria = new OrderSearchCriteria(OrderStatus.PENDING_PAYMENT, userId, TestData.VENDOR_A,
                base, base.plus(Duration.ofDays(1)));

        StepVerifier.create(repository.search(criteria, new OrderSort(OrderSortField.TOTAL_AMOUNT, true),
                        FIRST_PAGE).map(Order::getId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(large.getId(), small.getId()))
                .verifyComplete();
        StepVerifier.create(repository.countMatching(criteria))
                .expectNext(2L)
                .verifyComplete();
        StepVerifier.create(repository.search(new OrderSearchCriteria(null, userId, null, null, null),
                        OrderSort.NEWEST_FIRST, FIRST_PAGE).map(Order::getId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(late.getId(), large.getId(), small.getId(),
                        early.getId()))
                .verifyComplete();
    }

    @Test
    void findsExpiredUnpaidOrdersOldestFirst() {
        Instant now = Instant.parse("2032-01-01T12:00:00Z");
        Order older = expiring(now.minus(Duration.ofMinutes(10)), OrderStatus.PENDING_PAYMENT);
        Order newer = expiring(now.minus(Duration.ofMinutes(1)), OrderStatus.PAYMENT_FAILED);
        Order future = expiring(now.plus(Duration.ofMinutes(5)), OrderStatus.PENDING_PAYMENT);
        Order paid = expiring(now.minus(Duration.ofMinutes(20)), OrderStatus.CONFIRMED);
        insertAll(older, newer, future, paid);

        StepVerifier.create(repository.findExpired(now, 500)
                        .filter(order -> List.of(older.getId(), newer.getId(), future.getId(), paid.getId())
                                .contains(order.getId()))
                        .map(Order::getId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(older.getId(), newer.getId()))
                .verifyComplete();
    }

    private static Order order(String userId, OrderStatus status, String total, Instant createdAt) {
        Order order = TestData.pendingOrder(userId);
        order.setStatus(status);
        order.setTotalAmount(new BigDecimal(total));
        order.setCreatedAt(createdAt);
        return order;
    }

    private static Order expiring(Instant expiresAt, OrderStatus status) {
        Order order = TestData.pendingOrder(Ids.newId());
        order.setStatus(status);
        order.setExpiresAt(expiresAt);
        return order;
    }

    private static void insertAll(Order... orders) {
        for (Order order : orders) {
            repository.insert(order).as(StepVerifier::create).expectNextCount(1).verifyComplete();
        }
    }
}
