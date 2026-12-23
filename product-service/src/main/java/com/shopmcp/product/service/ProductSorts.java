package com.shopmcp.product.service;

import com.shopmcp.product.repository.ProductSortField;
import com.shopmcp.product.web.SortQuery;
import java.util.Set;

final class ProductSorts {

    static final SortQuery NEWEST_FIRST = new SortQuery(ProductSortField.CREATED_AT.apiName(), true);
    static final SortQuery CHEAPEST_FIRST = new SortQuery(ProductSortField.PRICE.apiName(), false);
    static final Set<String> PUBLIC_FIELDS = Set.of(ProductSortField.PRICE.apiName(),
            ProductSortField.CREATED_AT.apiName(), ProductSortField.NAME.apiName());
    static final Set<String> MANAGED_FIELDS = Set.of(ProductSortField.CREATED_AT.apiName(),
            ProductSortField.UPDATED_AT.apiName(), ProductSortField.NAME.apiName(), ProductSortField.PRICE.apiName());

    private ProductSorts() {
    }

    static ProductSortField field(SortQuery sort) {
        return ProductSortField.fromApiName(sort.field())
                .orElseThrow(() -> new IllegalArgumentException("Unsupported sort field " + sort.field()));
    }
}
