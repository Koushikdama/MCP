package com.shopmcp.order.client.dto;

import java.time.Instant;

public record UserSearchDto(String search, String role, String status, Instant createdFrom, Instant createdTo, int page,
                            int size, String sort) {
}
