package com.shopmcp.notification.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
