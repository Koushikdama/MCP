package com.shopmcp.inventory.exception;

public class InvalidStockAdjustmentException extends InventoryException {

    public InvalidStockAdjustmentException(String detail) {
        super(InventoryErrorCode.INVALID_STOCK_ADJUSTMENT, detail);
    }
}
