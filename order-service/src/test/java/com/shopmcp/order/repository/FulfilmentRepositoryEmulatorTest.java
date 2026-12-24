package com.shopmcp.order.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class FulfilmentRepositoryEmulatorTest {

    private static final PageQuery FIRST_PAGE = PageQuery.of(0, 20);

    private static Firestore firestore;
    private static OrderRepository orders;
    private static FulfilmentRepository fulfilments;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        FulfilmentDocumentMapper fulfilmentMapper = new FulfilmentDocumentMapper();
        orders = new OrderRepository(firestore, new OrderDocumentMapper(), fulfilmentMapper);
        fulfilments = new FulfilmentRepository(firestore, fulfilmentMapper);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void lineIsFoundByIdOnceTheOrderIsPaidAndFollowsTheOrder() {
        Order order = TestData.pendingOrder(Ids.newId());
        OrderItem line = order.itemsOf(TestData.VENDOR_A).getFirst();
        orders.insert(order).as(StepVerifier::create).expectNextCount(1).verifyComplete();

        StepVerifier.create(fulfilments.findById(line.getId())).verifyComplete();

        StepVerifier.create(orders.update(order.getId(), current -> {
                    current.setConfirmedAt(TestData.NOW);
                    current.recordStatus(OrderStatus.CONFIRMED, "Paid", Actor.user(current.getUserId()), TestData.NOW);
                }).then(fulfilments.findById(line.getId())))
                .assertNext(stored -> {
                    assertThat(stored.orderId()).isEqualTo(order.getId());
                    assertThat(stored.orderNumber()).isEqualTo(order.getOrderNumber());
                    assertThat(stored.orderStatus()).isEqualTo(OrderStatus.CONFIRMED);
                    assertThat(stored.userId()).isEqualTo(order.getUserId());
                    assertThat(stored.vendorId()).isEqualTo(TestData.VENDOR_A);
                    assertThat(stored.sku()).isEqualTo("ACME-EB-141");
                    assertThat(stored.unitPrice()).isEqualByComparingTo("1299.00");
                    assertThat(stored.quantity()).isEqualTo(1);
                    assertThat(stored.status()).isEqualTo(FulfilmentStatus.PENDING);
                    assertThat(stored.shippingAddress().postalCode()).isEqualTo("560001");
                    assertThat(stored.placedAt()).isEqualTo(TestData.NOW);
                    assertThat(stored.confirmedAt()).isEqualTo(TestData.NOW);
                })
                .verifyComplete();

        StepVerifier.create(orders.update(order.getId(), current -> {
                    current.findItem(line.getId()).orElseThrow().ship("Delhivery", "DLV4839201776IN", TestData.NOW);
                    current.recordStatus(OrderStatus.PARTIALLY_SHIPPED, "Shipped",
                            Actor.vendor(TestData.VENDOR_A_USER), TestData.NOW);
                }).then(fulfilments.findById(line.getId())))
                .assertNext(stored -> {
                    assertThat(stored.status()).isEqualTo(FulfilmentStatus.SHIPPED);
                    assertThat(stored.orderStatus()).isEqualTo(OrderStatus.PARTIALLY_SHIPPED);
                    assertThat(stored.carrier()).isEqualTo("Delhivery");
                    assertThat(stored.shippedAt()).isEqualTo(TestData.NOW);
                })
                .verifyComplete();
    }

    @Test
    void searchFiltersByVendorOrderStatusAndPlacementNewestFirst() {
        String vendorId = Ids.newId();
        String otherVendor = Ids.newId();
        Instant base = Instant.parse("2033-05-01T00:00:00Z");
        Order older = placed(TestData.confirmedOrder(Ids.newId()), vendorId, otherVendor, base);
        Order newer = placed(TestData.confirmedOrder(Ids.newId()), vendorId, otherVendor, base.plusSeconds(60));
        Order shipped = placed(TestData.confirmedOrder(Ids.newId()), vendorId, otherVendor, base.plusSeconds(120));
        shipped.itemsOf(vendorId).forEach(item -> item.ship("Delhivery", "DLV4839201776IN", TestData.NOW));
        Order unpaid = placed(TestData.pendingOrder(Ids.newId()), vendorId, otherVendor, base.plusSeconds(180));
        Order late = placed(TestData.confirmedOrder(Ids.newId()), vendorId, otherVendor, base.plus(Duration.ofDays(5)));
        insertAll(older, newer, shipped, unpaid, late);
        Instant to = base.plus(Duration.ofDays(1));

        StepVerifier.create(fulfilments.search(new FulfilmentSearchCriteria(vendorId, null, null, base, to), FIRST_PAGE)
                        .map(Fulfilment::orderId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(shipped.getId(), newer.getId(), older.getId()))
                .verifyComplete();
        StepVerifier.create(fulfilments.search(new FulfilmentSearchCriteria(vendorId, null, FulfilmentStatus.PENDING,
                        base, to), FIRST_PAGE).map(Fulfilment::orderId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(newer.getId(), older.getId()))
                .verifyComplete();
        StepVerifier.create(fulfilments.search(new FulfilmentSearchCriteria(null, older.getId(), null, null, null),
                        FIRST_PAGE).map(Fulfilment::vendorId).collectList())
                .assertNext(vendors -> assertThat(vendors).containsExactlyInAnyOrder(vendorId, otherVendor))
                .verifyComplete();
        StepVerifier.create(fulfilments.search(new FulfilmentSearchCriteria(vendorId, null, null, base, to),
                        PageQuery.of(1, 2)).map(Fulfilment::orderId).collectList())
                .assertNext(ids -> assertThat(ids).containsExactly(older.getId()))
                .verifyComplete();
        StepVerifier.create(fulfilments.countMatching(new FulfilmentSearchCriteria(vendorId, null,
                        FulfilmentStatus.SHIPPED, null, null)))
                .expectNext(1L)
                .verifyComplete();
        StepVerifier.create(fulfilments.countMatching(new FulfilmentSearchCriteria(otherVendor, null, null, base, to)))
                .expectNext(3L)
                .verifyComplete();
    }

    @Test
    void totalsAddUpLinesUnitsAndAmountOfAVendorInAPeriod() {
        String vendorId = Ids.newId();
        Instant base = Instant.parse("2034-05-01T00:00:00Z");
        Order first = placed(TestData.confirmedOrder(Ids.newId()), vendorId, Ids.newId(), base);
        Order second = placed(TestData.confirmedOrder(Ids.newId()), vendorId, Ids.newId(), base.plusSeconds(60));
        Order late = placed(TestData.confirmedOrder(Ids.newId()), vendorId, Ids.newId(), base.plus(Duration.ofDays(5)));
        insertAll(first, second, late);
        Instant to = base.plus(Duration.ofDays(1));

        StepVerifier.create(fulfilments.totals(new FulfilmentSearchCriteria(vendorId, null, FulfilmentStatus.PENDING,
                        base, to)))
                .assertNext(totals -> {
                    assertThat(totals.orderLines()).isEqualTo(2);
                    assertThat(totals.units()).isEqualTo(2);
                    assertThat(totals.amount()).isEqualByComparingTo("2598.00");
                })
                .verifyComplete();
        StepVerifier.create(fulfilments.totals(new FulfilmentSearchCriteria(vendorId, null, FulfilmentStatus.SHIPPED,
                        base, to)))
                .assertNext(totals -> assertThat(totals.amount()).isEqualByComparingTo("0.00"))
                .verifyComplete();
    }

    private static Order placed(Order order, String firstVendor, String secondVendor, Instant createdAt) {
        order.getItems().get(0).setVendorId(firstVendor);
        order.getItems().get(1).setVendorId(secondVendor);
        order.setCreatedAt(createdAt);
        return order;
    }

    private static void insertAll(Order... toInsert) {
        for (Order order : toInsert) {
            orders.insert(order).as(StepVerifier::create).expectNextCount(1).verifyComplete();
        }
    }
}
