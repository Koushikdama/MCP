package com.shopmcp.user.exception;

public class AdminTargetForbiddenException extends ShopException {

    public AdminTargetForbiddenException() {
        super(ErrorCode.FORBIDDEN, "Only an ADMIN may change the status of a user who holds ADMIN.");
    }
}
