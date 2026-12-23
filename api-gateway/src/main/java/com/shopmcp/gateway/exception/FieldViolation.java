package com.shopmcp.gateway.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
