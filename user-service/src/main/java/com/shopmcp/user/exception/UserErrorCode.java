package com.shopmcp.user.exception;

import org.springframework.http.HttpStatus;

public enum UserErrorCode {

    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "Email already exists"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid credentials"),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN, "Account disabled"),
    EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "Email not verified"),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "Account locked"),
    WEAK_PASSWORD(HttpStatus.BAD_REQUEST, "Weak password"),
    CURRENT_PASSWORD_INCORRECT(HttpStatus.BAD_REQUEST, "Current password incorrect"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),
    ADDRESS_NOT_FOUND(HttpStatus.NOT_FOUND, "Address not found"),
    ADDRESS_LIMIT_REACHED(HttpStatus.CONFLICT, "Address limit reached"),
    CANNOT_MODIFY_SELF(HttpStatus.CONFLICT, "Cannot modify self"),
    ROLE_NOT_ASSIGNABLE(HttpStatus.BAD_REQUEST, "Role not assignable"),
    ROLE_NOT_FOUND(HttpStatus.NOT_FOUND, "Role not found"),
    ROLE_ALREADY_EXISTS(HttpStatus.CONFLICT, "Role already exists"),
    RESERVED_ROLE_NAME(HttpStatus.BAD_REQUEST, "Reserved role name"),
    INVALID_PERMISSION(HttpStatus.BAD_REQUEST, "Invalid permission"),
    SYSTEM_ROLE_IMMUTABLE(HttpStatus.CONFLICT, "System role immutable"),
    ROLE_IN_USE(HttpStatus.CONFLICT, "Role in use"),
    CUSTOM_ROLE_LIMIT_REACHED(HttpStatus.CONFLICT, "Custom role limit reached"),
    LAST_ADMIN(HttpStatus.CONFLICT, "Last admin");

    private final HttpStatus status;
    private final String title;

    UserErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
