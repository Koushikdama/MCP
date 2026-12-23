package com.shopmcp.user.exception;

public class IdentityProviderException extends ShopException {

    public IdentityProviderException(String detail, Throwable cause) {
        super(ErrorCode.INTERNAL_ERROR, detail, cause);
    }
}
