package com.shopmcp.inventory.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
