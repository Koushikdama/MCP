package com.shopmcp.gateway.google;

public record GoogleIdentity(String subject, String email, boolean emailVerified, String firstName,
                             String lastName) {
}
