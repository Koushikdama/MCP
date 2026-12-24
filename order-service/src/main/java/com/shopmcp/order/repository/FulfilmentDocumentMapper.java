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
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.OrderStatus;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
public class FulfilmentDocumentMapper {

    public Map<String, Object> toDocument(Fulfilment fulfilment) {
        Map<String, Object> document = new HashMap<>();
        document.put(OrderFields.ID, fulfilment.id());
        document.put(OrderFields.ORDER_ID, fulfilment.orderId());
        document.put(OrderFields.ORDER_NUMBER, fulfilment.orderNumber());
        document.put(OrderFields.ORDER_STATUS, name(fulfilment.orderStatus()));
        document.put(OrderFields.USER_ID, fulfilment.userId());
        document.put(OrderFields.VENDOR_ID, fulfilment.vendorId());
        document.put(OrderFields.PRODUCT_ID, fulfilment.productId());
        document.put(OrderFields.SKU, fulfilment.sku());
        document.put(OrderFields.PRODUCT_NAME, fulfilment.productName());
        document.put(OrderFields.IMAGE_URL, fulfilment.imageUrl());
        document.put(OrderFields.UNIT_PRICE_MINOR, minorUnits(fulfilment.unitPrice()));
        document.put(OrderFields.QUANTITY, (long) fulfilment.quantity());
        document.put(OrderFields.RETURNED_QUANTITY, (long) fulfilment.returnedQuantity());
        document.put(OrderFields.LINE_TOTAL_MINOR, minorUnits(fulfilment.lineTotal()));
        document.put(OrderFields.CURRENCY, fulfilment.currency());
        document.put(OrderFields.STATUS, name(fulfilment.status()));
        document.put(OrderFields.CARRIER, fulfilment.carrier());
        document.put(OrderFields.TRACKING_NUMBER, fulfilment.trackingNumber());
        document.put(OrderFields.SHIPPED_AT, timestamp(fulfilment.shippedAt()));
        document.put(OrderFields.DELIVERED_AT, timestamp(fulfilment.deliveredAt()));
        document.put(OrderFields.SHIPPING_ADDRESS, OrderDocumentMapper.addressDocument(fulfilment.shippingAddress()));
        document.put(OrderFields.PLACED_AT, timestamp(fulfilment.placedAt()));
        document.put(OrderFields.CONFIRMED_AT, timestamp(fulfilment.confirmedAt()));
        document.put(OrderFields.UPDATED_AT, timestamp(fulfilment.updatedAt()));
        return document;
    }

    public Fulfilment fromSnapshot(DocumentSnapshot snapshot) {
        return fromData(Objects.requireNonNull(snapshot.getData()));
    }

    public Fulfilment fromData(Map<String, Object> data) {
        return new Fulfilment(string(data, OrderFields.ID), string(data, OrderFields.ORDER_ID),
                string(data, OrderFields.ORDER_NUMBER), enumValue(data, OrderFields.ORDER_STATUS, OrderStatus.class),
                string(data, OrderFields.USER_ID), string(data, OrderFields.VENDOR_ID),
                string(data, OrderFields.PRODUCT_ID), string(data, OrderFields.SKU),
                string(data, OrderFields.PRODUCT_NAME), string(data, OrderFields.IMAGE_URL),
                money(data, OrderFields.UNIT_PRICE_MINOR), integer(data, OrderFields.QUANTITY),
                integer(data, OrderFields.RETURNED_QUANTITY),
                money(data, OrderFields.LINE_TOTAL_MINOR), string(data, OrderFields.CURRENCY),
                enumValue(data, OrderFields.STATUS, FulfilmentStatus.class), string(data, OrderFields.CARRIER),
                string(data, OrderFields.TRACKING_NUMBER), instant(data, OrderFields.SHIPPED_AT),
                instant(data, OrderFields.DELIVERED_AT),
                OrderDocumentMapper.address(DocumentValues.map(data, OrderFields.SHIPPING_ADDRESS)),
                instant(data, OrderFields.PLACED_AT), instant(data, OrderFields.CONFIRMED_AT),
                instant(data, OrderFields.UPDATED_AT));
    }
}
