package com.shopmcp.product.repository;

import java.util.Arrays;
import java.util.Optional;

public enum ProductSortField {

    CREATED_AT("createdAt", ProductDocuments.CREATED_AT),
    UPDATED_AT("updatedAt", ProductDocuments.UPDATED_AT),
    NAME("name", ProductDocuments.NAME_SORT),
    PRICE("price", ProductDocuments.PRICE_MINOR);

    private final String apiName;
    private final String documentField;

    ProductSortField(String apiName, String documentField) {
        this.apiName = apiName;
        this.documentField = documentField;
    }

    public String apiName() {
        return apiName;
    }

    String documentField() {
        return documentField;
    }

    public static Optional<ProductSortField> fromApiName(String apiName) {
        return Arrays.stream(values()).filter(field -> field.apiName.equals(apiName)).findFirst();
    }
}
