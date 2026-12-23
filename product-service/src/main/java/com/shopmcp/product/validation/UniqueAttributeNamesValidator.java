package com.shopmcp.product.validation;

import com.shopmcp.product.dto.request.ProductAttributeRequest;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public class UniqueAttributeNamesValidator
        implements ConstraintValidator<UniqueAttributeNames, List<ProductAttributeRequest>> {

    @Override
    public boolean isValid(List<ProductAttributeRequest> attributes, ConstraintValidatorContext context) {
        if (attributes == null) {
            return true;
        }
        Set<String> seen = new HashSet<>();
        return attributes.stream()
                .filter(Objects::nonNull)
                .map(ProductAttributeRequest::name)
                .filter(Objects::nonNull)
                .map(name -> name.trim().toLowerCase(Locale.ROOT))
                .allMatch(seen::add);
    }
}
