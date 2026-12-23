package com.shopmcp.inventory.validation;

import com.shopmcp.inventory.dto.request.StockItemRequest;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.List;
import java.util.Objects;

public class DistinctProductIdsValidator implements ConstraintValidator<DistinctProductIds, List<StockItemRequest>> {

    @Override
    public boolean isValid(List<StockItemRequest> items, ConstraintValidatorContext context) {
        if (items == null) {
            return true;
        }
        List<String> productIds = items.stream()
                .filter(Objects::nonNull)
                .map(StockItemRequest::productId)
                .filter(Objects::nonNull)
                .toList();
        return productIds.stream().distinct().count() == productIds.size();
    }
}
