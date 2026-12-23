package com.shopmcp.gateway.client.dto;

public record OobCodeRequest(String oobCode) {

    @Override
    public String toString() {
        return "OobCodeRequest[]";
    }
}
