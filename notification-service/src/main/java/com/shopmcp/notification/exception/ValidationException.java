package com.shopmcp.notification.exception;

import java.util.List;
import java.util.Map;

public class ValidationException extends ShopException {

    public ValidationException(String detail, List<FieldViolation> violations) {
        super(ErrorCode.VALIDATION_FAILED.name(), ErrorCode.VALIDATION_FAILED.status(),
                ErrorCode.VALIDATION_FAILED.title(), detail, Map.of(ProblemProperties.ERRORS, violations));
    }

    public ValidationException(String field, String message, Object rejectedValue) {
        this(message, List.of(new FieldViolation(field, message, rejectedValue)));
    }
}
