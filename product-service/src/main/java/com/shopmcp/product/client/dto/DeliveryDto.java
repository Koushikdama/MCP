package com.shopmcp.product.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DeliveryDto(boolean delivered, Instant deliveredAt) {
}
