package com.shopmcp.user.exception;

public class RoleInUseException extends UserServiceException {

    public RoleInUseException(String name, long holders) {
        super(UserErrorCode.ROLE_IN_USE, "Role " + name + " is held by " + holders + " user(s). Revoke it first.");
    }
}
