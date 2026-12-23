package com.shopmcp.notification.dto.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.shopmcp.notification.entity.PushPlatform;
import com.shopmcp.notification.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterDeviceRequest(
        @NotBlank
        @Size(max = MAX_TOKEN_LENGTH)
        @Pattern(regexp = ValidationPatterns.PUSH_TOKEN, message = ValidationPatterns.PUSH_TOKEN_MESSAGE)
        String token,
        @NotNull
        @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
        PushPlatform platform) {

    public static final int MAX_TOKEN_LENGTH = 4096;
}
