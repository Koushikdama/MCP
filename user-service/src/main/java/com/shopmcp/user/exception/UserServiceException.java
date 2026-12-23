package com.shopmcp.user.exception;

import java.util.Map;

public abstract class UserServiceException extends ShopException {

    protected UserServiceException(UserErrorCode code, String detail) {
        super(code.name(), code.status(), code.title(), detail);
    }

    protected UserServiceException(UserErrorCode code, String detail, Map<String, Object> properties) {
        super(code.name(), code.status(), code.title(), detail, properties);
    }
}
