package com.shopmcp.gateway.oauth2;

import com.fasterxml.jackson.annotation.JsonProperty;

public record OAuth2ErrorResponse(String error, @JsonProperty("error_description") String errorDescription) {
}
