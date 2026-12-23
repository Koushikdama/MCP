package com.shopmcp.notification.client.dto;

import java.util.List;

public record UserSummaryDto(String id,
                             String email,
                             String firstName,
                             String lastName,
                             String phone,
                             String status,
                             List<String> roles) {
}
