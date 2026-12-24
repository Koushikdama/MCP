package com.shopmcp.order.repository;

import com.google.cloud.Timestamp;
import com.shopmcp.order.repository.support.FirestoreValues;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class DocumentValues {

    private DocumentValues() {
    }

    static String string(Map<String, Object> data, String field) {
        Object value = data.get(field);
        return value == null ? null : value.toString();
    }

    static Instant instant(Map<String, Object> data, String field) {
        return data.get(field) instanceof Timestamp timestamp
                ? Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos())
                : null;
    }

    static Timestamp timestamp(Instant instant) {
        return FirestoreValues.timestamp(instant);
    }

    static BigDecimal money(Map<String, Object> data, String field) {
        return data.get(field) instanceof Number number ? Money.fromMinorUnits(number.longValue()) : null;
    }

    static BigDecimal moneyOrZero(Map<String, Object> data, String field) {
        BigDecimal amount = money(data, field);
        return amount == null ? Money.normalize(BigDecimal.ZERO) : amount;
    }

    static Long minorUnits(BigDecimal amount) {
        return FirestoreValues.minorUnits(amount);
    }

    static int integer(Map<String, Object> data, String field) {
        return data.get(field) instanceof Number number ? Math.toIntExact(number.longValue()) : 0;
    }

    static <E extends Enum<E>> E enumValue(Map<String, Object> data, String field, Class<E> type) {
        String value = string(data, field);
        return value == null ? null : Enum.valueOf(type, value);
    }

    static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Map<String, Object> data, String field) {
        return data.get(field) instanceof Map<?, ?> nested ? (Map<String, Object>) nested : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> maps(Map<String, Object> data, String field) {
        if (data.get(field) instanceof List<?> list) {
            return list.stream()
                    .filter(Map.class::isInstance)
                    .map(element -> (Map<String, Object>) element)
                    .toList();
        }
        return List.of();
    }
}
