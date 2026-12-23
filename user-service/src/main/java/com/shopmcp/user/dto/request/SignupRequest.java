package com.shopmcp.user.dto.request;

import com.shopmcp.user.validation.ValidationPatterns;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SignupRequest(
        @NotBlank @Size(max = 50) String firstName,
        @Size(max = 50) String lastName,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank String password,
        @Pattern(regexp = ValidationPatterns.PHONE) String phone) {

    @Override
    public String toString() {
        return "SignupRequest[firstName=" + firstName + "]";
    }
}
