package com.shopmcp.product.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = UniqueAttributeNamesValidator.class)
public @interface UniqueAttributeNames {

    String message() default "attribute names must be unique";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
