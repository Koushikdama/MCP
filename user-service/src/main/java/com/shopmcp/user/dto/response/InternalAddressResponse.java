package com.shopmcp.user.dto.response;

public record InternalAddressResponse(String id, String fullName, String phone, String line1, String line2,
                                      String city, String state, String postalCode, String country) {
}
