package com.shopmcp.user.exception;

public class RoleNotAssignableException extends UserServiceException {

    public RoleNotAssignableException(String role) {
        super(UserErrorCode.ROLE_NOT_ASSIGNABLE, "Role " + role + " cannot be assigned through this API.");
    }
}
