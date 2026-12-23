package com.shopmcp.inventory.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = DistinctProductIdsValidator.class)
public @interface DistinctProductIds {

    String message() default "must contain distinct productIds";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
