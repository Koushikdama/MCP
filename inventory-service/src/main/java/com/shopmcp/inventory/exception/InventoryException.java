package com.shopmcp.inventory.exception;

import java.util.Map;

public abstract class InventoryException extends ShopException {

    protected InventoryException(InventoryErrorCode errorCode, String detail) {
        this(errorCode, detail, Map.of());
    }

    protected InventoryException(InventoryErrorCode errorCode, String detail, Map<String, Object> properties) {
        super(errorCode.name(), errorCode.status(), errorCode.title(), detail, properties);
    }
}
