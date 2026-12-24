package com.shopmcp.order.entity;

public enum CouponRejection {

    UNKNOWN("This coupon code does not exist."),
    INACTIVE("This coupon is no longer active."),
    NOT_STARTED("This coupon is not valid yet."),
    EXPIRED("This coupon has expired."),
    USED_UP("This coupon has reached its usage limit."),
    ALREADY_USED("You have already used this coupon."),
    MINIMUM_NOT_REACHED("Your cart is below the minimum amount for this coupon."),
    CHANGED("This coupon changed while you were checking out. Try again.");

    private final String detail;

    CouponRejection(String detail) {
        this.detail = detail;
    }

    public String detail() {
        return detail;
    }
}
