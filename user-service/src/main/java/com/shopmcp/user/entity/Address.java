package com.shopmcp.user.entity;

import java.time.Instant;

public record Address(String id, String userId, AddressLabel label, String fullName, String phone, String line1,
                      String line2, String city, String state, String postalCode, String country,
                      boolean defaultAddress, Instant createdAt, Instant updatedAt) {

    public Address withDefault(boolean newDefault, Instant now) {
        return new Address(id, userId, label, fullName, phone, line1, line2, city, state, postalCode, country,
                newDefault, createdAt, now);
    }
}
