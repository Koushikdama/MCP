package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class StockReturnRejectedException extends ShopException {

    public StockReturnRejectedException(String orderId, String code, HttpStatus status) {
        super(code, status, "Stock return rejected", "Inventory rejected the stock return for order " + orderId + ".");
    }
}
