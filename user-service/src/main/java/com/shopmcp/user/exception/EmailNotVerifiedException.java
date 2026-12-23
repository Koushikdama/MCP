package com.shopmcp.user.exception;

public class EmailNotVerifiedException extends UserServiceException {

    public EmailNotVerifiedException() {
        super(UserErrorCode.EMAIL_NOT_VERIFIED,
                "Verify your email address before signing in. Check your inbox for the verification link.");
    }
}
