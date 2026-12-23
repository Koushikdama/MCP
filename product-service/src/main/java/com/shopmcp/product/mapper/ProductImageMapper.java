package com.shopmcp.product.mapper;

import com.shopmcp.product.dto.response.ProductImageResponse;
import com.shopmcp.product.entity.ProductImage;

public final class ProductImageMapper {

    private ProductImageMapper() {
    }

    public static ProductImageResponse toResponse(ProductImage image) {
        return new ProductImageResponse(image.id(), image.url(), image.contentType(), image.sizeBytes(),
                image.altText(), image.primary(), image.displayOrder(), image.createdAt());
    }
}
