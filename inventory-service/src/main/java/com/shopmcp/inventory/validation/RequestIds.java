package com.shopmcp.inventory.validation;

import com.shopmcp.inventory.exception.ValidationException;
import java.util.regex.Pattern;

public final class RequestIds {

    private static final Pattern UUID_FORMAT =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private RequestIds() {
    }

    public static String requireUuid(String field, String value) {
        if (value == null || !UUID_FORMAT.matcher(value).matches()) {
            throw new ValidationException(field, "must be a valid UUID", value);
        }
        return value;
    }
}
