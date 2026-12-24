package com.shopmcp.order.mapper;

import com.shopmcp.order.dto.response.FulfilmentResponse;
import com.shopmcp.order.entity.Fulfilment;
import org.springframework.stereotype.Component;

@Component
public class FulfilmentMapper {

    private final OrderMapper orderMapper;

    public FulfilmentMapper(OrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }

    public FulfilmentResponse toResponse(Fulfilment fulfilment) {
        return response(fulfilment, false);
    }

    public FulfilmentResponse toFullResponse(Fulfilment fulfilment) {
        return response(fulfilment, true);
    }

    private FulfilmentResponse response(Fulfilment fulfilment, boolean full) {
        return new FulfilmentResponse(fulfilment.id(), fulfilment.orderId(), fulfilment.orderNumber(),
                fulfilment.orderStatus(), fulfilment.placedAt(), fulfilment.confirmedAt(), fulfilment.vendorId(),
                full ? fulfilment.userId() : null, fulfilment.productId(), fulfilment.productName(),
                fulfilment.imageUrl(), fulfilment.sku(), fulfilment.quantity(),
                fulfilment.returnedQuantity(), fulfilment.unitPrice(),
                fulfilment.lineTotal(), fulfilment.currency(), fulfilment.status(), fulfilment.carrier(),
                fulfilment.trackingNumber(), fulfilment.shippedAt(), fulfilment.deliveredAt(),
                orderMapper.toAddressResponse(fulfilment.shippingAddress()));
    }
}
