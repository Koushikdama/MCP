package com.shopmcp.inventory.dto.request;

import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.exception.ValidationException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

public record MovementFilter(StockMovementType type, Instant from, Instant to) {

    private static final String TYPE = "type";
    private static final String FROM = "from";
    private static final String TO = "to";

    public MovementFilter {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ValidationException(FROM, "must not be after to", from.toString());
        }
    }

    public static MovementFilter parse(String type, String from, String to) {
        return new MovementFilter(parseType(type), parseInstant(FROM, from), parseInstant(TO, to));
    }

    private static StockMovementType parseType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        return Arrays.stream(StockMovementType.values())
                .filter(candidate -> candidate.name().equals(type))
                .findFirst()
                .orElseThrow(() -> new ValidationException(TYPE,
                        "must be one of " + Arrays.toString(StockMovementType.values()), type));
    }

    private static Instant parseInstant(String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new ValidationException(field, "must be an ISO-8601 instant", value);
        }
    }
}
