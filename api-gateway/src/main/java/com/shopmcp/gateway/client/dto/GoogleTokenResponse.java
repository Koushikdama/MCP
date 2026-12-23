package com.shopmcp.gateway.client.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record GoogleTokenResponse(@JsonProperty("id_token") String idToken) {

    @Override
    public String toString() {
        return "GoogleTokenResponse[]";
    }
}
