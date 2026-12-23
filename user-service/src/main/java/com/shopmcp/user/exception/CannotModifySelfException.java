package com.shopmcp.user.exception;

public class CannotModifySelfException extends UserServiceException {

    public CannotModifySelfException(String detail) {
        super(UserErrorCode.CANNOT_MODIFY_SELF, detail);
    }
}
