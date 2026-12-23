package com.shopmcp.vendor.exception;

public record FieldViolation(String field, String message, Object rejectedValue) {
}
