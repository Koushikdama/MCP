package com.shopmcp.order.dto.response;

import java.time.Instant;

public record DeliveryStatusResponse(boolean delivered, Instant deliveredAt) {
}
