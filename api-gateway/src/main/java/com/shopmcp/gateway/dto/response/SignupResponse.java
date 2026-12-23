package com.shopmcp.gateway.dto.response;

public record SignupResponse(String userId, String email, boolean emailVerified, boolean verificationEmailSent) {
}
