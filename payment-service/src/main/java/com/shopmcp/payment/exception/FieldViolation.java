package com.shopmcp.payment.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
