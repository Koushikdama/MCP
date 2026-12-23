package com.shopmcp.user.entity;

import java.time.Instant;

public record FederatedIdentity(String userId, String provider, String subject, String email, Instant linkedAt) {

    public static final String GOOGLE_PROVIDER = "google.com";
}
