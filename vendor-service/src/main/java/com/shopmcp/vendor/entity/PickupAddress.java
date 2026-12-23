package com.shopmcp.vendor.entity;

public record PickupAddress(String line1, String line2, String city, String state, String postalCode,
                            String country) {

    public static final String COUNTRY_INDIA = "IN";

    public static PickupAddress inIndia(String line1, String line2, String city, String state, String postalCode) {
        return new PickupAddress(line1, line2, city, state, postalCode, COUNTRY_INDIA);
    }
}
