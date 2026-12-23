package com.shopmcp.gateway.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SignupRequest(
        @NotBlank @Size(max = 50) String firstName,
        @Size(max = 50) String lastName,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(max = 128) String password,
        @Pattern(regexp = SignupRequest.PHONE) String phone) {

    public static final String PHONE = "^\\+?[1-9]\\d{9,14}$";

    @Override
    public String toString() {
        return "SignupRequest[firstName=" + firstName + "]";
    }
}
