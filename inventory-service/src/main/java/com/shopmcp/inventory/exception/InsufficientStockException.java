package com.shopmcp.inventory.exception;

import com.shopmcp.inventory.dto.response.UnavailableItemDto;
import java.util.List;
import java.util.Map;

public class InsufficientStockException extends InventoryException {

    public static final String UNAVAILABLE_ITEMS = "unavailableItems";

    private final List<UnavailableItemDto> unavailableItems;

    public InsufficientStockException(List<UnavailableItemDto> unavailableItems) {
        super(InventoryErrorCode.INSUFFICIENT_STOCK, unavailableItems.size() + " item(s) cannot be reserved.",
                Map.of(UNAVAILABLE_ITEMS, List.copyOf(unavailableItems)));
        this.unavailableItems = List.copyOf(unavailableItems);
    }

    public List<UnavailableItemDto> getUnavailableItems() {
        return unavailableItems;
    }
}
