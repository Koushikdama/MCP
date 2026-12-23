package com.shopmcp.vendor.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record VisibilityUpdateResultDto(int updatedCount) {
}
