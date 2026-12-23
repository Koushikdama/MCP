package com.shopmcp.vendor.dto.request;

import com.shopmcp.vendor.validation.TextNormalizer;
import com.shopmcp.vendor.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PickupAddressRequest(
        @NotBlank @Size(max = ValidationPatterns.ADDRESS_LINE_MAX) String line1,
        @Size(max = ValidationPatterns.ADDRESS_LINE_MAX) String line2,
        @NotBlank @Size(max = ValidationPatterns.CITY_MAX) String city,
        @NotBlank @Size(max = ValidationPatterns.STATE_MAX) String state,
        @NotBlank @Pattern(regexp = ValidationPatterns.POSTAL_CODE, message = ValidationPatterns.POSTAL_CODE_MESSAGE)
        String postalCode) {

    public PickupAddressRequest {
        line1 = TextNormalizer.trim(line1);
        line2 = TextNormalizer.trim(line2);
        city = TextNormalizer.trim(city);
        state = TextNormalizer.trim(state);
        postalCode = TextNormalizer.trim(postalCode);
    }
}
