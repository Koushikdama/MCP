package com.shopmcp.product.validation;

import com.shopmcp.product.dto.request.ProductSearchCriteria;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class PriceRangeValidator implements ConstraintValidator<ValidPriceRange, ProductSearchCriteria> {

    private static final String FIELD = "maxPrice";

    @Override
    public boolean isValid(ProductSearchCriteria criteria, ConstraintValidatorContext context) {
        if (criteria == null || criteria.minPrice() == null || criteria.maxPrice() == null
                || criteria.maxPrice().compareTo(criteria.minPrice()) >= 0) {
            return true;
        }
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                .addPropertyNode(FIELD)
                .addConstraintViolation();
        return false;
    }
}
