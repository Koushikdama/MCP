package com.shopmcp.user.exception;

import java.util.List;
import java.util.Map;

public class InvalidPermissionException extends UserServiceException {

    public InvalidPermissionException(String detail, List<FieldViolation> violations) {
        super(UserErrorCode.INVALID_PERMISSION, detail, Map.of(ProblemProperties.ERRORS, List.copyOf(violations)));
    }
}
