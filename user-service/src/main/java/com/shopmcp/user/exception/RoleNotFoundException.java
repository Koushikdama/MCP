package com.shopmcp.user.exception;

public class RoleNotFoundException extends UserServiceException {

    public RoleNotFoundException(String role) {
        super(UserErrorCode.ROLE_NOT_FOUND, "Role " + role + " was not found.");
    }
}
