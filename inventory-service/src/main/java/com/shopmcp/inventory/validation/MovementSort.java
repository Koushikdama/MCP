package com.shopmcp.inventory.validation;

import com.shopmcp.inventory.exception.ValidationException;
import com.shopmcp.inventory.web.SortQuery;
import java.util.Set;

public final class MovementSort {

    public static final SortQuery FIXED = new SortQuery("createdAt", true);
    private static final String PARAMETER = "sort";
    private static final String FIXED_VALUE = "createdAt,desc";

    private MovementSort() {
    }

    public static SortQuery requireFixed(String sort) {
        SortQuery parsed = SortQuery.parse(sort, Set.of(FIXED.field()), FIXED);
        if (!FIXED.equals(parsed)) {
            throw new ValidationException(PARAMETER, "must be " + FIXED_VALUE, sort);
        }
        return parsed;
    }
}
