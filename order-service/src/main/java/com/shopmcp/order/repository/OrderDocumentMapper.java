package com.shopmcp.order.repository;

import static com.shopmcp.order.repository.DocumentValues.enumValue;
import static com.shopmcp.order.repository.DocumentValues.instant;
import static com.shopmcp.order.repository.DocumentValues.integer;
import static com.shopmcp.order.repository.DocumentValues.minorUnits;
import static com.shopmcp.order.repository.DocumentValues.money;
import static com.shopmcp.order.repository.DocumentValues.name;
import static com.shopmcp.order.repository.DocumentValues.string;
import static com.shopmcp.order.repository.DocumentValues.timestamp;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.ChangedByRole;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.entity.ShippingAddress;
import com.shopmcp.order.entity.StatusHistoryEntry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
public class OrderDocumentMapper {

    public Map<String, Object> toDocument(Order order) {
        Map<String, Object> document = new HashMap<>();
        document.put(OrderFields.ID, order.getId());
        document.put(OrderFields.ORDER_NUMBER, order.getOrderNumber());
        document.put(OrderFields.USER_ID, order.getUserId());
        document.put(OrderFields.STATUS, name(order.getStatus()));
        document.put(OrderFields.CANCELLATION_REASON, name(order.getCancellationReason()));
        document.put(OrderFields.SUBTOTAL_MINOR, minorUnits(order.getSubtotal()));
        document.put(OrderFields.COUPON_CODE, order.getCouponCode());
        document.put(OrderFields.DISCOUNT_MINOR, minorUnits(order.getDiscount()));
        document.put(OrderFields.SHIPPING_FEE_MINOR, minorUnits(order.getShippingFee()));
        document.put(OrderFields.TOTAL_AMOUNT_MINOR, minorUnits(order.getTotalAmount()));
        document.put(OrderFields.CURRENCY, order.getCurrency());
        document.put(OrderFields.ITEM_COUNT, (long) order.getItemCount());
        document.put(OrderFields.SHIPPING_ADDRESS, addressDocument(order.getShippingAddress()));
        document.put(OrderFields.RESERVATION_ID, order.getReservationId());
        document.put(OrderFields.PAYMENT_ID, order.getPaymentId());
        document.put(OrderFields.PAYMENT_STATUS, name(order.getPaymentStatus()));
        document.put(OrderFields.PAYMENT_LOCK_UNTIL, timestamp(order.getPaymentLockUntil()));
        document.put(OrderFields.NOTE, order.getNote());
        document.put(OrderFields.EXPIRES_AT, timestamp(order.getExpiresAt()));
        document.put(OrderFields.CONFIRMED_AT, timestamp(order.getConfirmedAt()));
        document.put(OrderFields.SHIPPED_AT, timestamp(order.getShippedAt()));
        document.put(OrderFields.DELIVERED_AT, timestamp(order.getDeliveredAt()));
        document.put(OrderFields.CANCELLED_AT, timestamp(order.getCancelledAt()));
        document.put(OrderFields.CREATED_AT, timestamp(order.getCreatedAt()));
        document.put(OrderFields.UPDATED_AT, timestamp(order.getUpdatedAt()));
        document.put(OrderFields.ITEMS, order.getItems().stream().map(this::itemDocument).toList());
        document.put(OrderFields.STATUS_HISTORY, order.getStatusHistory().stream().map(this::historyDocument).toList());
        document.put(OrderFields.VENDOR_IDS, List.copyOf(order.vendorIds()));
        return document;
    }

    public Order fromSnapshot(DocumentSnapshot snapshot) {
        return fromData(Objects.requireNonNull(snapshot.getData()));
    }

    public Order fromData(Map<String, Object> data) {
        Order order = new Order();
        order.setId(string(data, OrderFields.ID));
        order.setOrderNumber(string(data, OrderFields.ORDER_NUMBER));
        order.setUserId(string(data, OrderFields.USER_ID));
        order.setStatus(enumValue(data, OrderFields.STATUS, OrderStatus.class));
        order.setCancellationReason(enumValue(data, OrderFields.CANCELLATION_REASON, CancellationReason.class));
        order.setSubtotal(money(data, OrderFields.SUBTOTAL_MINOR));
        order.setCouponCode(string(data, OrderFields.COUPON_CODE));
        order.setDiscount(DocumentValues.moneyOrZero(data, OrderFields.DISCOUNT_MINOR));
        order.setShippingFee(money(data, OrderFields.SHIPPING_FEE_MINOR));
        order.setTotalAmount(money(data, OrderFields.TOTAL_AMOUNT_MINOR));
        order.setCurrency(string(data, OrderFields.CURRENCY));
        order.setItemCount(integer(data, OrderFields.ITEM_COUNT));
        order.setShippingAddress(address(DocumentValues.map(data, OrderFields.SHIPPING_ADDRESS)));
        order.setReservationId(string(data, OrderFields.RESERVATION_ID));
        order.setPaymentId(string(data, OrderFields.PAYMENT_ID));
        order.setPaymentStatus(enumValue(data, OrderFields.PAYMENT_STATUS, PaymentStatusSnapshot.class));
        order.setPaymentLockUntil(instant(data, OrderFields.PAYMENT_LOCK_UNTIL));
        order.setNote(string(data, OrderFields.NOTE));
        order.setExpiresAt(instant(data, OrderFields.EXPIRES_AT));
        order.setConfirmedAt(instant(data, OrderFields.CONFIRMED_AT));
        order.setShippedAt(instant(data, OrderFields.SHIPPED_AT));
        order.setDeliveredAt(instant(data, OrderFields.DELIVERED_AT));
        order.setCancelledAt(instant(data, OrderFields.CANCELLED_AT));
        order.setCreatedAt(instant(data, OrderFields.CREATED_AT));
        order.setUpdatedAt(instant(data, OrderFields.UPDATED_AT));
        order.setItems(DocumentValues.maps(data, OrderFields.ITEMS).stream().map(this::item).toList());
        order.setStatusHistory(DocumentValues.maps(data, OrderFields.STATUS_HISTORY).stream()
                .map(this::history).toList());
        return order;
    }

    static Map<String, Object> addressDocument(ShippingAddress address) {
        Map<String, Object> document = new HashMap<>();
        if (address == null) {
            return document;
        }
        document.put(OrderFields.FULL_NAME, address.fullName());
        document.put(OrderFields.PHONE, address.phone());
        document.put(OrderFields.LINE1, address.line1());
        document.put(OrderFields.LINE2, address.line2());
        document.put(OrderFields.CITY, address.city());
        document.put(OrderFields.STATE, address.state());
        document.put(OrderFields.POSTAL_CODE, address.postalCode());
        document.put(OrderFields.COUNTRY, address.country());
        return document;
    }

    static ShippingAddress address(Map<String, Object> data) {
        if (data.isEmpty()) {
            return null;
        }
        return new ShippingAddress(string(data, OrderFields.FULL_NAME), string(data, OrderFields.PHONE),
                string(data, OrderFields.LINE1), string(data, OrderFields.LINE2), string(data, OrderFields.CITY),
                string(data, OrderFields.STATE), string(data, OrderFields.POSTAL_CODE),
                string(data, OrderFields.COUNTRY));
    }

    private Map<String, Object> itemDocument(OrderItem item) {
        Map<String, Object> document = new HashMap<>();
        document.put(OrderFields.ID, item.getId());
        document.put(OrderFields.PRODUCT_ID, item.getProductId());
        document.put(OrderFields.VENDOR_ID, item.getVendorId());
        document.put(OrderFields.SKU, item.getSku());
        document.put(OrderFields.PRODUCT_NAME, item.getProductName());
        document.put(OrderFields.IMAGE_URL, item.getImageUrl());
        document.put(OrderFields.UNIT_PRICE_MINOR, minorUnits(item.getUnitPrice()));
        document.put(OrderFields.QUANTITY, (long) item.getQuantity());
        document.put(OrderFields.LINE_TOTAL_MINOR, minorUnits(item.getLineTotal()));
        document.put(OrderFields.DISCOUNT_MINOR, minorUnits(item.getDiscount()));
        document.put(OrderFields.RETURNED_QUANTITY, (long) item.getReturnedQuantity());
        document.put(OrderFields.OPEN_RETURN_ID, item.getOpenReturnId());
        document.put(OrderFields.FULFILMENT_STATUS, name(item.getFulfilmentStatus()));
        document.put(OrderFields.CARRIER, item.getCarrier());
        document.put(OrderFields.TRACKING_NUMBER, item.getTrackingNumber());
        document.put(OrderFields.SHIPPED_AT, timestamp(item.getShippedAt()));
        document.put(OrderFields.DELIVERED_AT, timestamp(item.getDeliveredAt()));
        document.put(OrderFields.CREATED_AT, timestamp(item.getCreatedAt()));
        document.put(OrderFields.UPDATED_AT, timestamp(item.getUpdatedAt()));
        return document;
    }

    private OrderItem item(Map<String, Object> data) {
        OrderItem item = new OrderItem();
        item.setId(string(data, OrderFields.ID));
        item.setProductId(string(data, OrderFields.PRODUCT_ID));
        item.setVendorId(string(data, OrderFields.VENDOR_ID));
        item.setSku(string(data, OrderFields.SKU));
        item.setProductName(string(data, OrderFields.PRODUCT_NAME));
        item.setImageUrl(string(data, OrderFields.IMAGE_URL));
        item.setUnitPrice(money(data, OrderFields.UNIT_PRICE_MINOR));
        item.setQuantity(integer(data, OrderFields.QUANTITY));
        item.setLineTotal(money(data, OrderFields.LINE_TOTAL_MINOR));
        item.setDiscount(DocumentValues.moneyOrZero(data, OrderFields.DISCOUNT_MINOR));
        item.setReturnedQuantity(integer(data, OrderFields.RETURNED_QUANTITY));
        item.setOpenReturnId(string(data, OrderFields.OPEN_RETURN_ID));
        item.setFulfilmentStatus(enumValue(data, OrderFields.FULFILMENT_STATUS, FulfilmentStatus.class));
        item.setCarrier(string(data, OrderFields.CARRIER));
        item.setTrackingNumber(string(data, OrderFields.TRACKING_NUMBER));
        item.setShippedAt(instant(data, OrderFields.SHIPPED_AT));
        item.setDeliveredAt(instant(data, OrderFields.DELIVERED_AT));
        item.setCreatedAt(instant(data, OrderFields.CREATED_AT));
        item.setUpdatedAt(instant(data, OrderFields.UPDATED_AT));
        return item;
    }

    private Map<String, Object> historyDocument(StatusHistoryEntry entry) {
        Map<String, Object> document = new HashMap<>();
        document.put(OrderFields.ID, entry.id());
        document.put(OrderFields.FROM_STATUS, name(entry.fromStatus()));
        document.put(OrderFields.TO_STATUS, name(entry.toStatus()));
        document.put(OrderFields.REASON, entry.reason());
        document.put(OrderFields.CHANGED_BY, entry.changedBy());
        document.put(OrderFields.CHANGED_BY_ROLE, name(entry.changedByRole()));
        document.put(OrderFields.CREATED_AT, timestamp(entry.createdAt()));
        return document;
    }

    private StatusHistoryEntry history(Map<String, Object> data) {
        return new StatusHistoryEntry(string(data, OrderFields.ID),
                enumValue(data, OrderFields.FROM_STATUS, OrderStatus.class),
                enumValue(data, OrderFields.TO_STATUS, OrderStatus.class),
                string(data, OrderFields.REASON),
                string(data, OrderFields.CHANGED_BY),
                enumValue(data, OrderFields.CHANGED_BY_ROLE, ChangedByRole.class),
                instant(data, OrderFields.CREATED_AT));
    }
}
