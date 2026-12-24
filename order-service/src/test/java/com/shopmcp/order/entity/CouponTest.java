package com.shopmcp.order.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.order.support.TestData;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CouponTest {

    private static final BigDecimal SUBTOTAL = new BigDecimal("1000.00");

    @Test
    void rejectionsFollowTheRules() {
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 0).rejection(SUBTOTAL, 0, TestData.NOW))
                .isEmpty();
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, false, 0).rejection(SUBTOTAL, 0, TestData.NOW))
                .contains(CouponRejection.INACTIVE);
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 5).rejection(SUBTOTAL, 0, TestData.NOW))
                .contains(CouponRejection.USED_UP);
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 0).rejection(SUBTOTAL, 1, TestData.NOW))
                .contains(CouponRejection.ALREADY_USED);
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 0)
                .rejection(new BigDecimal("99.99"), 0, TestData.NOW)).contains(CouponRejection.MINIMUM_NOT_REACHED);
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 0)
                .rejection(SUBTOTAL, 0, TestData.NOW.plusSeconds(3600))).contains(CouponRejection.EXPIRED);
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 0)
                .rejection(SUBTOTAL, 0, TestData.NOW.minusSeconds(3600))).contains(CouponRejection.NOT_STARTED);
    }

    @Test
    void discountIsCappedAndNeverMakesAnOrderFree() {
        assertThat(coupon(CouponType.PERCENT, "15.00", null, 5, true, 0).discountFor(SUBTOTAL))
                .isEqualByComparingTo("150.00");
        assertThat(coupon(CouponType.PERCENT, "15.00", "100.00", 5, true, 0).discountFor(SUBTOTAL))
                .isEqualByComparingTo("100.00");
        assertThat(coupon(CouponType.FIXED, "5000.00", null, 5, true, 0).discountFor(SUBTOTAL))
                .isEqualByComparingTo("999.00");
        assertThat(coupon(CouponType.FIXED, "50.00", null, 5, true, 0).discountFor(new BigDecimal("0.50")))
                .isEqualByComparingTo("0.00");
    }

    private static Coupon coupon(CouponType type, String value, String maxDiscount, Integer usageLimit,
                                 boolean active, long used) {
        return new Coupon("SAVE", null, type, new BigDecimal(value),
                maxDiscount == null ? null : new BigDecimal(maxDiscount), new BigDecimal("100.00"),
                TestData.NOW.minusSeconds(60), TestData.NOW.plusSeconds(60), usageLimit, 1, active, used,
                TestData.ADMIN_ID, TestData.NOW, TestData.NOW);
    }
}
