package com.shopmcp.notification.exception;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class ShopException extends RuntimeException {

    private final String code;
    private final HttpStatus status;
    private final String title;
    private final Map<String, Object> properties;

    public ShopException(String code, HttpStatus status, String title, String detail) {
        this(code, status, title, detail, Map.of(), null);
    }

    public ShopException(String code, HttpStatus status, String title, String detail, Map<String, Object> properties) {
        this(code, status, title, detail, properties, null);
    }

    public ShopException(String code, HttpStatus status, String title, String detail,
                         Map<String, Object> properties, Throwable cause) {
        super(detail, cause);
        this.code = code;
        this.status = status;
        this.title = title;
        this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
    }

    public ShopException(ErrorCode errorCode, String detail) {
        this(errorCode.name(), errorCode.status(), errorCode.title(), detail);
    }

    public ShopException(ErrorCode errorCode, String detail, Throwable cause) {
        this(errorCode.name(), errorCode.status(), errorCode.title(), detail, Map.of(), cause);
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }

    public Map<String, Object> getProperties() {
        return properties;
    }
}
