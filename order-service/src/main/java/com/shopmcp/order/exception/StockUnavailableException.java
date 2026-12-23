package com.shopmcp.order.exception;

import com.shopmcp.order.client.dto.UnavailableStockDto;
import java.util.List;
import org.springframework.http.HttpStatus;

public class StockUnavailableException extends ShopException {

    private final List<UnavailableStockDto> unavailableItems;

    public StockUnavailableException(List<UnavailableStockDto> unavailableItems) {
        super(InsufficientStockException.CODE, HttpStatus.CONFLICT, "Insufficient stock",
                "Inventory cannot hold every item of the order.");
        this.unavailableItems = List.copyOf(unavailableItems);
    }

    public List<UnavailableStockDto> unavailableItems() {
        return unavailableItems;
    }
}
