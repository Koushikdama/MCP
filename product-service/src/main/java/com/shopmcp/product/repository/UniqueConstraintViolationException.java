package com.shopmcp.product.repository;

public class UniqueConstraintViolationException extends RuntimeException {

    private final String constraint;

    public UniqueConstraintViolationException(String constraint) {
        super("Unique constraint violated: " + constraint);
        this.constraint = constraint;
    }

    public String constraint() {
        return constraint;
    }

    public boolean violates(String candidate) {
        return constraint.equals(candidate);
    }
}
