package com.shopmcp.order.exception;

import com.shopmcp.order.entity.CouponRejection;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class CouponNotApplicableException extends ShopException {

    public static final String CODE = "COUPON_NOT_APPLICABLE";

    public CouponNotApplicableException(CouponRejection rejection) {
        super(CODE, HttpStatus.CONFLICT, "Coupon not applicable", rejection.detail(),
                Map.of("reason", rejection.name()));
    }
}
