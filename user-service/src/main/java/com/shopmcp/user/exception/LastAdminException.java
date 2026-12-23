package com.shopmcp.user.exception;

public class LastAdminException extends UserServiceException {

    public LastAdminException() {
        super(UserErrorCode.LAST_ADMIN, "The last active admin cannot lose the ADMIN role or be disabled.");
    }
}
