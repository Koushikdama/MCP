package com.shopmcp.order.repository;

public record OrderSort(OrderSortField field, boolean descending) {

    public static final OrderSort NEWEST_FIRST = new OrderSort(OrderSortField.CREATED_AT, true);
}
