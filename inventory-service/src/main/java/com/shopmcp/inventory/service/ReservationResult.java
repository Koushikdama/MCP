package com.shopmcp.inventory.service;

import com.shopmcp.inventory.dto.response.ReservationDto;

public record ReservationResult(ReservationDto reservation, boolean created) {
}
