package com.shopmcp.vendor.dto.request;

import com.shopmcp.vendor.validation.TextNormalizer;
import com.shopmcp.vendor.validation.ValidationPatterns;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ApplyVendorRequest(
        @NotBlank
        @Size(min = ValidationPatterns.STORE_NAME_MIN, max = ValidationPatterns.STORE_NAME_MAX)
        @Pattern(regexp = ValidationPatterns.STORE_NAME, message = ValidationPatterns.STORE_NAME_MESSAGE)
        String storeName,
        @Size(max = ValidationPatterns.DESCRIPTION_MAX) String description,
        @NotBlank @Email @Size(max = ValidationPatterns.EMAIL_MAX) String businessEmail,
        @NotBlank @Pattern(regexp = ValidationPatterns.PHONE, message = ValidationPatterns.PHONE_MESSAGE)
        String businessPhone,
        @NotBlank @Pattern(regexp = ValidationPatterns.GSTIN, message = ValidationPatterns.GSTIN_MESSAGE)
        String gstin,
        @NotNull @Valid PickupAddressRequest pickupAddress) {

    public ApplyVendorRequest {
        storeName = TextNormalizer.collapseWhitespace(storeName);
        businessEmail = TextNormalizer.lowerCase(businessEmail);
        businessPhone = TextNormalizer.trim(businessPhone);
        gstin = TextNormalizer.upperCase(gstin);
    }
}
