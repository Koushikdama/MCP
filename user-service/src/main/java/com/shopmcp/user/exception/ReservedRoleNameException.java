package com.shopmcp.user.exception;

public class ReservedRoleNameException extends UserServiceException {

    public ReservedRoleNameException(String name) {
        super(UserErrorCode.RESERVED_ROLE_NAME, "The role name " + name + " is reserved.");
    }
}
