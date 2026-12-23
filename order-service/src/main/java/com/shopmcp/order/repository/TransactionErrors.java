package com.shopmcp.order.repository;

import com.shopmcp.order.exception.ShopException;

final class TransactionErrors {

    private TransactionErrors() {
    }

    static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ShopException) {
                return current;
            }
            current = current.getCause();
        }
        return error;
    }
}
