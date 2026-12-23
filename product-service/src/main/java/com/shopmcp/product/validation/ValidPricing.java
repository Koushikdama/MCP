package com.shopmcp.product.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = PricingValidator.class)
public @interface ValidPricing {

    String message() default "must be greater than or equal to price";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
