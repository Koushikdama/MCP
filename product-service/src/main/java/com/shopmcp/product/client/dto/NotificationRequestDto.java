package com.shopmcp.product.client.dto;

import java.util.List;

public record NotificationRequestDto(String recipientType, String recipientId, String type, String title,
                                     String message, List<String> channels, String referenceType,
                                     String referenceId) {
}
