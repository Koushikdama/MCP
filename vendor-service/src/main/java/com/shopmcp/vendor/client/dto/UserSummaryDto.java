package com.shopmcp.vendor.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record UserSummaryDto(String id, String email, String firstName, String lastName, String phone,
                             String status, List<String> roles) {
}
