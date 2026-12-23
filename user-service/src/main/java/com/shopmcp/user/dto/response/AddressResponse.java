package com.shopmcp.user.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.shopmcp.user.entity.AddressLabel;
import java.time.Instant;

public record AddressResponse(String id, AddressLabel label, String fullName, String phone, String line1,
                              String line2, String city, String state, String postalCode, String country,
                              @JsonProperty("isDefault") boolean isDefault, Instant createdAt, Instant updatedAt) {
}
