package com.shopmcp.order.client.dto;

import java.util.List;

public record ProductBatchRequest(List<String> productIds) {
}
