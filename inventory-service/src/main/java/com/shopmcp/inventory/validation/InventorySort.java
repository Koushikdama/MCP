package com.shopmcp.inventory.validation;

import com.shopmcp.inventory.web.SortQuery;
import java.util.Set;

public final class InventorySort {

    public static final Set<String> FIELDS = Set.of("updatedAt", "availableQuantity", "createdAt");
    public static final SortQuery DEFAULT = new SortQuery("updatedAt", true);

    private InventorySort() {
    }

    public static SortQuery parse(String sort) {
        return SortQuery.parse(sort, FIELDS, DEFAULT);
    }
}
