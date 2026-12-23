package com.shopmcp.product.validation;

import com.shopmcp.product.dto.request.PricedRequest;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class PricingValidator implements ConstraintValidator<ValidPricing, PricedRequest> {

    private static final String FIELD = "mrp";

    @Override
    public boolean isValid(PricedRequest request, ConstraintValidatorContext context) {
        if (request == null || request.price() == null || request.mrp() == null
                || request.mrp().compareTo(request.price()) >= 0) {
            return true;
        }
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                .addPropertyNode(FIELD)
                .addConstraintViolation();
        return false;
    }
}
