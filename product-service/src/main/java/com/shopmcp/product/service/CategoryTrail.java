package com.shopmcp.product.service;

import com.shopmcp.product.dto.response.CategoryRefResponse;
import com.shopmcp.product.entity.Category;
import java.util.List;

record CategoryTrail(Category category, List<CategoryRefResponse> breadcrumb) {

    CategoryTrail {
        breadcrumb = List.copyOf(breadcrumb);
    }

    static CategoryTrail missing() {
        return new CategoryTrail(null, List.of());
    }
}
