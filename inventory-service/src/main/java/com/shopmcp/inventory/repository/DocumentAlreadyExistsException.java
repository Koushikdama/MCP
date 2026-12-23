package com.shopmcp.inventory.repository;

public class DocumentAlreadyExistsException extends RuntimeException {

    public DocumentAlreadyExistsException(Throwable cause) {
        super("The document already exists.", cause);
    }
}
