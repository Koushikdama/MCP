package com.shopmcp.user.exception;

public class RoleAlreadyExistsException extends UserServiceException {

    public RoleAlreadyExistsException(String name) {
        super(UserErrorCode.ROLE_ALREADY_EXISTS, "A role named " + name + " already exists.");
    }
}
