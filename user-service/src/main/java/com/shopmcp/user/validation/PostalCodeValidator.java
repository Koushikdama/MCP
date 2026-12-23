package com.shopmcp.user.validation;

import com.shopmcp.user.dto.request.AddressRequest;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

public class PostalCodeValidator implements ConstraintValidator<ValidPostalCode, AddressRequest> {

    private static final Pattern PIN_CODE = Pattern.compile(ValidationPatterns.PIN_CODE_IN);
    private static final String POSTAL_CODE_FIELD = "postalCode";

    @Override
    public boolean isValid(AddressRequest request, ConstraintValidatorContext context) {
        if (request == null || request.postalCode() == null || !ValidationPatterns.INDIA.equals(request.country())) {
            return true;
        }
        if (PIN_CODE.matcher(request.postalCode()).matches()) {
            return true;
        }
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                .addPropertyNode(POSTAL_CODE_FIELD)
                .addConstraintViolation();
        return false;
    }
}
