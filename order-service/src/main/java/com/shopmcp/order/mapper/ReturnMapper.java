package com.shopmcp.order.mapper;

import com.shopmcp.order.dto.response.ReturnResponse;
import com.shopmcp.order.entity.ReturnRequest;
import org.springframework.stereotype.Component;

@Component
public class ReturnMapper {

    public ReturnResponse toCustomerResponse(ReturnRequest request) {
        return response(request, null, null);
    }

    public ReturnResponse toStoreResponse(ReturnRequest request) {
        return response(request, null, request.decidedBy());
    }

    public ReturnResponse toFullResponse(ReturnRequest request) {
        return response(request, request.userId(), request.decidedBy());
    }

    private static ReturnResponse response(ReturnRequest request, String userId, String decidedBy) {
        return new ReturnResponse(request.id(), request.orderId(), request.orderNumber(), request.itemId(), userId,
                request.vendorId(), request.productId(), request.productName(), request.quantity(),
                request.reason(), request.comment(), request.status(), request.refundAmount(), request.currency(),
                request.restock(), request.decisionNote(), decidedBy, request.decidedByRole(),
                request.requestedAt(), request.decidedAt(), request.completedAt());
    }
}
