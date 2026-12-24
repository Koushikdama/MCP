package com.shopmcp.product.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record Product(String id, String vendorId, String categoryId, String sku, String name, String slug,
                      String description, String brand, BigDecimal price, BigDecimal mrp, String currency,
                      ProductStatus status, boolean vendorActive, boolean deactivatedByAdmin,
                      List<ProductAttribute> attributes, List<ProductImage> images, long version,
                      Instant createdAt, Instant updatedAt, ProductRating rating) {

    public Product {
        rating = rating == null ? ProductRating.NONE : rating;
        attributes = attributes == null ? List.of() : List.copyOf(attributes);
        images = images == null ? List.of() : images.stream()
                .sorted(Comparator.comparingInt(ProductImage::displayOrder))
                .toList();
    }

    public boolean isPubliclyVisible() {
        return status == ProductStatus.ACTIVE && vendorActive;
    }

    public boolean isOwnedBy(String candidateVendorId) {
        return vendorId.equals(candidateVendorId);
    }

    public Optional<ProductImage> primaryImage() {
        return images.stream().filter(ProductImage::primary).findFirst();
    }

    public Optional<ProductImage> image(String imageId) {
        return images.stream().filter(image -> image.id().equals(imageId)).findFirst();
    }

    public Product withStatus(ProductStatus newStatus, Instant now) {
        return new Product(id, vendorId, categoryId, sku, name, slug, description, brand, price, mrp, currency,
                newStatus, vendorActive, deactivatedByAdmin, attributes, images, version + 1, createdAt, now, rating);
    }

    public Product withModeratedStatus(ProductStatus newStatus, Instant now) {
        return new Product(id, vendorId, categoryId, sku, name, slug, description, brand, price, mrp, currency,
                newStatus, vendorActive, newStatus == ProductStatus.INACTIVE, attributes, images, version + 1,
                createdAt, now, rating);
    }

    public Product withEditableFields(EditableFields fields, Instant now) {
        return new Product(id, vendorId, fields.categoryId(), sku, fields.name(), slug, fields.description(),
                fields.brand(), fields.price(), fields.mrp(), currency, status, vendorActive, deactivatedByAdmin,
                fields.attributes(), images, version + 1, createdAt, now, rating);
    }

    public Product withImages(List<ProductImage> newImages) {
        return new Product(id, vendorId, categoryId, sku, name, slug, description, brand, price, mrp, currency,
                status, vendorActive, deactivatedByAdmin, attributes, newImages, version, createdAt, updatedAt,
                rating);
    }

    public record EditableFields(String name, String description, String brand, BigDecimal price, BigDecimal mrp,
                                 String categoryId, List<ProductAttribute> attributes) {
    }
}
