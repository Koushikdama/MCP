package com.shopmcp.gateway.client.dto;

public record FederatedSessionRequest(String provider, String subject, String email, boolean emailVerified,
                                      String firstName, String lastName) {

    public static final String GOOGLE = "google.com";
}
