package com.shopmcp.order.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.entity.CouponRejection;
import com.shopmcp.order.entity.CouponType;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.exception.CouponNotApplicableException;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class CouponEmulatorTest {

    private static Firestore firestore;
    private static CouponRepository coupons;
    private static OrderRepository orders;

    @BeforeAll
    static void connect() {
        firestore = EmulatorFirestore.create();
        coupons = new CouponRepository(firestore);
        orders = new OrderRepository(firestore, new OrderDocumentMapper(), new FulfilmentDocumentMapper());
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @Test
    void usageLimitHoldsWhenCustomersCheckOutTogether() {
        coupons.insert(coupon("LIMIT2", 2, 1)).block();

        List<Boolean> placed = Flux.range(0, 6)
                .flatMap(index -> orders.insert(orderWith("LIMIT2", Ids.newId())).thenReturn(true)
                        .onErrorResume(CouponNotApplicableException.class, error -> Mono.just(false)))
                .collectList().block(Duration.ofSeconds(60));

        assertThat(placed).filteredOn(success -> success).hasSize(2);
        assertThat(coupons.findByCode("LIMIT2").block().usedCount()).isEqualTo(2);
    }

    @Test
    void cancelledOrderGivesTheCouponBackOnce() {
        String userId = Ids.newId();
        coupons.insert(coupon("ONCE", null, 1)).block();
        Order order = orders.insert(orderWith("ONCE", userId)).block();
        StepVerifier.create(orders.insert(orderWith("ONCE", userId)))
                .expectErrorSatisfies(error -> assertThat(((CouponNotApplicableException) error).getProperties())
                        .containsEntry("reason", CouponRejection.ALREADY_USED.name()))
                .verify();

        orders.update(order.getId(), current -> current.cancel(CancellationReason.USER_REQUESTED, "changed my mind",
                Actor.user(userId), TestData.NOW)).block();
        orders.update(order.getId(), current -> current.setNote("still cancelled")).block();

        assertThat(coupons.countUses("ONCE", userId).block()).isZero();
        assertThat(coupons.findByCode("ONCE").block().usedCount()).isZero();
        StepVerifier.create(orders.insert(orderWith("ONCE", userId))).expectNextCount(1).verifyComplete();
    }

    @Test
    void couponChangedDuringCheckoutIsRefusedAndRuleUpdatesKeepTheCount() {
        coupons.insert(coupon("MOVING", null, 5)).block();
        orders.insert(orderWith("MOVING", Ids.newId())).block();
        coupons.updateRules("MOVING", existing -> new Coupon(existing.code(), "now bigger", CouponType.FIXED,
                new BigDecimal("200.00"), null, null, null, existing.expiresAt(), null, 5, true, 0,
                existing.createdBy(), existing.createdAt(), TestData.NOW)).block();

        assertThat(coupons.findByCode("MOVING").block().usedCount()).isEqualTo(1);
        StepVerifier.create(orders.insert(orderWith("MOVING", Ids.newId())))
                .expectErrorSatisfies(error -> assertThat(((CouponNotApplicableException) error).getProperties())
                        .containsEntry("reason", CouponRejection.CHANGED.name()))
                .verify();
        assertThat(coupons.insert(coupon("MOVING", null, 1)).block()).isFalse();
        assertThat(coupons.updateRules("MISSING", existing -> existing).blockOptional()).isEmpty();
    }

    private static Order orderWith(String code, String userId) {
        Order order = TestData.pendingOrder(userId);
        order.setCouponCode(code);
        order.setDiscount(new BigDecimal("100.00"));
        return order;
    }

    private static Coupon coupon(String code, Integer usageLimit, int perUserLimit) {
        return new Coupon(code, null, CouponType.FIXED, new BigDecimal("100.00"), null, null, null,
                TestData.NOW.plusSeconds(3600), usageLimit, perUserLimit, true, 0, TestData.ADMIN_ID, TestData.NOW,
                TestData.NOW);
    }
}
