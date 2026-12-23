package com.shopmcp.user.dto.request;

import com.shopmcp.user.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @NotBlank @Size(max = 50) String firstName,
        @Size(max = 50) String lastName,
        @Pattern(regexp = ValidationPatterns.PHONE) String phone) {
}
