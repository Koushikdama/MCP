package com.shopmcp.order.client.dto;

public record AddressDto(String id, String fullName, String phone, String line1, String line2, String city,
                         String state, String postalCode, String country) {
}
