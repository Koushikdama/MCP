package com.shopmcp.order.exception;

import com.shopmcp.order.entity.ReturnStatus;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class InvalidReturnStateException extends ShopException {

    public static final String CODE = "INVALID_RETURN_STATE";

    public InvalidReturnStateException(ReturnStatus currentStatus) {
        super(CODE, HttpStatus.CONFLICT, "Invalid return state",
                "This return is " + currentStatus + " and cannot be changed.",
                Map.of("currentStatus", currentStatus.name()));
    }
}
