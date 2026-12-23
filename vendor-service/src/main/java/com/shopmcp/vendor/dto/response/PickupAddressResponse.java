package com.shopmcp.vendor.dto.response;

public record PickupAddressResponse(String line1, String line2, String city, String state, String postalCode,
                                    String country) {
}
