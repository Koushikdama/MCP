package com.shopmcp.user.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
