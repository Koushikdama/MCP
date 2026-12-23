package com.shopmcp.gateway.client.dto;

public record SendOobCodeRequest(String requestType, String idToken, String continueUrl) {

    public static final String VERIFY_EMAIL = "VERIFY_EMAIL";

    @Override
    public String toString() {
        return "SendOobCodeRequest[requestType=" + requestType + "]";
    }
}
