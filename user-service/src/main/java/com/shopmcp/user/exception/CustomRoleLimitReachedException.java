package com.shopmcp.user.exception;

public class CustomRoleLimitReachedException extends UserServiceException {

    public CustomRoleLimitReachedException(int limit) {
        super(UserErrorCode.CUSTOM_ROLE_LIMIT_REACHED, "At most " + limit + " custom roles can exist.");
    }
}
