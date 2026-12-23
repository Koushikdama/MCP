package com.shopmcp.order.exception;

import com.shopmcp.order.entity.OrderStatus;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class InvalidOrderStateException extends ShopException {

    public static final String CODE = "INVALID_ORDER_STATE";
    public static final String CURRENT_STATUS = "currentStatus";

    public InvalidOrderStateException(OrderStatus currentStatus, String detail) {
        super(CODE, HttpStatus.CONFLICT, "Invalid order state", detail, Map.of(CURRENT_STATUS, currentStatus.name()));
    }
}
