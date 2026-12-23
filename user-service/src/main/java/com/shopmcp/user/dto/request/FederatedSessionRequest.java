package com.shopmcp.user.dto.request;

import com.shopmcp.user.validation.ValidationPatterns;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record FederatedSessionRequest(
        @NotBlank @Pattern(regexp = ValidationPatterns.FEDERATED_PROVIDER) String provider,
        @NotBlank @Size(max = 255) String subject,
        @NotBlank @Email @Size(max = 254) String email,
        boolean emailVerified,
        @Size(max = 100) String firstName,
        @Size(max = 100) String lastName) {

    @Override
    public String toString() {
        return "FederatedSessionRequest[provider=" + provider + ", emailVerified=" + emailVerified + "]";
    }
}
