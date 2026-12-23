package com.shopmcp.user.exception;

public class SystemRoleImmutableException extends UserServiceException {

    public SystemRoleImmutableException(String name) {
        super(UserErrorCode.SYSTEM_ROLE_IMMUTABLE, "System role " + name + " cannot be changed or deleted.");
    }
}
