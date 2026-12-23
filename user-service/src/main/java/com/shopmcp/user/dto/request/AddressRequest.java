package com.shopmcp.user.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.shopmcp.user.entity.AddressLabel;
import com.shopmcp.user.validation.ValidPostalCode;
import com.shopmcp.user.validation.ValidationPatterns;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@ValidPostalCode
public record AddressRequest(
        AddressLabel label,
        @NotBlank @Size(max = 100) String fullName,
        @NotNull @Pattern(regexp = ValidationPatterns.PHONE) String phone,
        @NotBlank @Size(max = 200) String line1,
        @Size(max = 200) String line2,
        @NotBlank @Size(max = 100) String city,
        @NotBlank @Size(max = 100) String state,
        @NotBlank @Size(max = 10) String postalCode,
        @Pattern(regexp = ValidationPatterns.COUNTRY) String country,
        @JsonProperty("isDefault") Boolean isDefault) {

    public AddressRequest {
        label = label == null ? AddressLabel.HOME : label;
        fullName = trim(fullName);
        line1 = trim(line1);
        line2 = blankToNull(trim(line2));
        city = trim(city);
        state = trim(state);
        postalCode = trim(postalCode);
        country = country == null ? ValidationPatterns.INDIA : country.trim();
    }

    public boolean wantsDefault() {
        return Boolean.TRUE.equals(isDefault);
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
