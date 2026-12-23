package com.shopmcp.order.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
