package com.shopmcp.order.repository;

final class OrderFields {

    static final String ID = "id";
    static final String ORDER_NUMBER = "orderNumber";
    static final String USER_ID = "userId";
    static final String STATUS = "status";
    static final String CANCELLATION_REASON = "cancellationReason";
    static final String SUBTOTAL_MINOR = "subtotalMinor";
    static final String COUPON_CODE = "couponCode";
    static final String DISCOUNT_MINOR = "discountMinor";
    static final String SHIPPING_FEE_MINOR = "shippingFeeMinor";
    static final String TOTAL_AMOUNT_MINOR = "totalAmountMinor";
    static final String CURRENCY = "currency";
    static final String ITEM_COUNT = "itemCount";
    static final String SHIPPING_ADDRESS = "shippingAddress";
    static final String RESERVATION_ID = "reservationId";
    static final String PAYMENT_ID = "paymentId";
    static final String PAYMENT_STATUS = "paymentStatus";
    static final String PAYMENT_LOCK_UNTIL = "paymentLockUntil";
    static final String NOTE = "note";
    static final String EXPIRES_AT = "expiresAt";
    static final String CONFIRMED_AT = "confirmedAt";
    static final String SHIPPED_AT = "shippedAt";
    static final String DELIVERED_AT = "deliveredAt";
    static final String CANCELLED_AT = "cancelledAt";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String ITEMS = "items";
    static final String STATUS_HISTORY = "statusHistory";
    static final String VENDOR_IDS = "vendorIds";

    static final String FULL_NAME = "fullName";
    static final String PHONE = "phone";
    static final String LINE1 = "line1";
    static final String LINE2 = "line2";
    static final String CITY = "city";
    static final String STATE = "state";
    static final String POSTAL_CODE = "postalCode";
    static final String COUNTRY = "country";

    static final String PRODUCT_ID = "productId";
    static final String VENDOR_ID = "vendorId";
    static final String SKU = "sku";
    static final String PRODUCT_NAME = "productName";
    static final String IMAGE_URL = "imageUrl";
    static final String UNIT_PRICE_MINOR = "unitPriceMinor";
    static final String QUANTITY = "quantity";
    static final String LINE_TOTAL_MINOR = "lineTotalMinor";
    static final String RETURNED_QUANTITY = "returnedQuantity";
    static final String OPEN_RETURN_ID = "openReturnId";
    static final String FULFILMENT_STATUS = "fulfilmentStatus";
    static final String CARRIER = "carrier";
    static final String TRACKING_NUMBER = "trackingNumber";

    static final String FROM_STATUS = "fromStatus";
    static final String TO_STATUS = "toStatus";
    static final String REASON = "reason";
    static final String CHANGED_BY = "changedBy";
    static final String CHANGED_BY_ROLE = "changedByRole";

    static final String ORDER_ID = "orderId";
    static final String ORDER_STATUS = "orderStatus";
    static final String PLACED_AT = "placedAt";

    private OrderFields() {
    }
}
