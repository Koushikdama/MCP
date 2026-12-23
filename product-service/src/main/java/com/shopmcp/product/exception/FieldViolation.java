package com.shopmcp.product.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
