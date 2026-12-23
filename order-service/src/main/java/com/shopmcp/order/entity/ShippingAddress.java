package com.shopmcp.order.entity;

public record ShippingAddress(String fullName, String phone, String line1, String line2, String city, String state,
                              String postalCode, String country) {
}
