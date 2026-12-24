package com.shopmcp.order.client.dto;

import java.time.Instant;

public record VendorSearchDto(String search, String status, Instant createdFrom, Instant createdTo, int page, int size,
                              String sort) {
}
