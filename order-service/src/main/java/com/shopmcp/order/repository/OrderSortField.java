package com.shopmcp.order.repository;

public enum OrderSortField {

    CREATED_AT(OrderFields.CREATED_AT),
    TOTAL_AMOUNT(OrderFields.TOTAL_AMOUNT_MINOR);

    private final String documentField;

    OrderSortField(String documentField) {
        this.documentField = documentField;
    }

    String documentField() {
        return documentField;
    }
}
