package com.shopmcp.user.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                    @NotBlank String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[]";
    }
}
