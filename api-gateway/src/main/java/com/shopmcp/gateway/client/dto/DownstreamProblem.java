package com.shopmcp.gateway.client.dto;

import java.util.List;
import java.util.Map;

public record DownstreamProblem(String code, String title, String detail, List<Map<String, Object>> errors) {

    public DownstreamProblem {
        errors = errors == null ? List.of() : List.copyOf(errors);
    }
}
