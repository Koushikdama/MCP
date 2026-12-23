package com.shopmcp.order.client.dto;

import java.util.List;

public record DownstreamProblem(String code, String detail, List<UnavailableStockDto> unavailableItems) {

    public static final DownstreamProblem EMPTY = new DownstreamProblem(null, null, List.of());

    public DownstreamProblem {
        unavailableItems = unavailableItems == null ? List.of() : List.copyOf(unavailableItems);
    }

    public boolean hasCode(String expected) {
        return expected.equals(code);
    }
}
