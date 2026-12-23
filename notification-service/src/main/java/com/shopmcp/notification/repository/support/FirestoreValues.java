package com.shopmcp.notification.repository.support;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.notification.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public final class FirestoreValues {

    private FirestoreValues() {
    }

    public static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }

    public static Instant instant(DocumentSnapshot snapshot, String field) {
        Timestamp timestamp = snapshot.getTimestamp(field);
        return timestamp == null ? null : Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    public static BigDecimal money(DocumentSnapshot snapshot, String field) {
        Long minorUnits = snapshot.getLong(field);
        return minorUnits == null ? null : Money.fromMinorUnits(minorUnits);
    }

    public static Long minorUnits(BigDecimal amount) {
        return amount == null ? null : Money.toMinorUnits(amount);
    }

    public static int integer(DocumentSnapshot snapshot, String field) {
        Long value = snapshot.getLong(field);
        return value == null ? 0 : Math.toIntExact(value);
    }

    public static long longValue(DocumentSnapshot snapshot, String field) {
        Long value = snapshot.getLong(field);
        return value == null ? 0L : value;
    }

    public static boolean bool(DocumentSnapshot snapshot, String field) {
        return Boolean.TRUE.equals(snapshot.getBoolean(field));
    }

    public static <E extends Enum<E>> E enumValue(DocumentSnapshot snapshot, String field, Class<E> type) {
        return Optional.ofNullable(snapshot.getString(field)).map(value -> Enum.valueOf(type, value)).orElse(null);
    }

    public static List<String> strings(DocumentSnapshot snapshot, String field) {
        Object value = snapshot.get(field);
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }
}
