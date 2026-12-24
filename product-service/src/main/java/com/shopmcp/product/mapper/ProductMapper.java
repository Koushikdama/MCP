package com.shopmcp.product.mapper;

import com.shopmcp.product.client.dto.InventoryDto;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import com.shopmcp.product.dto.response.AvailabilityResponse;
import com.shopmcp.product.dto.response.CategoryRefResponse;
import com.shopmcp.product.dto.response.InventoryInfoResponse;
import com.shopmcp.product.dto.response.ManagedProductResponse;
import com.shopmcp.product.dto.response.ProductAttributeResponse;
import com.shopmcp.product.dto.response.ProductDetailResponse;
import com.shopmcp.product.dto.response.ProductSnapshotResponse;
import com.shopmcp.product.dto.response.ProductSummaryResponse;
import com.shopmcp.product.dto.response.VendorRefResponse;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductAttribute;
import com.shopmcp.product.entity.ProductImage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;

public final class ProductMapper {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ProductMapper() {
    }

    public static ProductSummaryResponse toSummary(Product product, Category category, VendorSummaryDto vendor,
                                                   Boolean inStock) {
        return new ProductSummaryResponse(product.id(), product.name(), product.slug(), product.brand(),
                product.price(), product.mrp(), product.currency(), discountPercent(product.price(), product.mrp()),
                primaryImageUrl(product), categoryRef(product.categoryId(), category),
                vendorRef(product.vendorId(), vendor), inStock,
                product.rating().average(), product.rating().count(),
                null, null, null, null, null, null);
    }

    public static ProductSummaryResponse toFullSummary(Product product, Category category, VendorSummaryDto vendor,
                                                       Boolean inStock) {
        return new ProductSummaryResponse(product.id(), product.name(), product.slug(), product.brand(),
                product.price(), product.mrp(), product.currency(), discountPercent(product.price(), product.mrp()),
                primaryImageUrl(product), categoryRef(product.categoryId(), category),
                vendorRef(product.vendorId(), vendor), inStock,
                product.rating().average(), product.rating().count(),
                product.vendorId(), product.sku(), product.status().name(), product.vendorActive(),
                product.createdAt(), product.updatedAt());
    }

    public static ProductDetailResponse toDetail(Product product, Category category,
                                                 List<CategoryRefResponse> breadcrumb, VendorSummaryDto vendor,
                                                 AvailabilityResponse availability) {
        return new ProductDetailResponse(product.id(), product.sku(), product.name(), product.slug(),
                product.description(), product.brand(), product.price(), product.mrp(), product.currency(),
                discountPercent(product.price(), product.mrp()), categoryRef(product.categoryId(), category),
                breadcrumb, vendorRef(product.vendorId(), vendor),
                product.images().stream().map(ProductImageMapper::toResponse).toList(),
                attributes(product), availability,
                product.rating().average(), product.rating().count(),
                product.createdAt(), product.updatedAt(), null, null, null);
    }

    public static ProductDetailResponse toFullDetail(Product product, Category category,
                                                     List<CategoryRefResponse> breadcrumb, VendorSummaryDto vendor,
                                                     AvailabilityResponse availability) {
        return new ProductDetailResponse(product.id(), product.sku(), product.name(), product.slug(),
                product.description(), product.brand(), product.price(), product.mrp(), product.currency(),
                discountPercent(product.price(), product.mrp()), categoryRef(product.categoryId(), category),
                breadcrumb, vendorRef(product.vendorId(), vendor),
                product.images().stream().map(ProductImageMapper::toResponse).toList(),
                attributes(product), availability,
                product.rating().average(), product.rating().count(),
                product.createdAt(), product.updatedAt(), product.vendorId(), product.status().name(),
                product.vendorActive());
    }

    public static ManagedProductResponse toManaged(Product product, Category category, InventoryDto inventory) {
        InventoryInfoResponse inventoryInfo = inventory == null ? null
                : new InventoryInfoResponse(inventory.availableQuantity(), inventory.reservedQuantity(),
                inventory.lowStockThreshold());
        return new ManagedProductResponse(product.id(), product.vendorId(), product.sku(), product.name(),
                product.slug(), product.description(), product.brand(), product.price(), product.mrp(),
                product.currency(), product.status().name(), product.vendorActive(), product.deactivatedByAdmin(),
                categoryRef(product.categoryId(), category),
                product.images().stream().map(ProductImageMapper::toResponse).toList(),
                attributes(product), inventoryInfo,
                product.rating().average(), product.rating().count(),
                product.version(), product.createdAt(), product.updatedAt());
    }

    public static ProductSnapshotResponse toSnapshot(Product product) {
        return new ProductSnapshotResponse(product.id(), product.vendorId(), product.sku(), product.name(),
                product.price(), product.currency(), product.status().name(), product.isPubliclyVisible(),
                primaryImageUrl(product));
    }

    public static VendorRefResponse vendorRef(String vendorId, VendorSummaryDto vendor) {
        return new VendorRefResponse(vendorId, vendor == null ? null : vendor.storeName());
    }

    public static Integer discountPercent(BigDecimal price, BigDecimal mrp) {
        if (price == null || mrp == null || mrp.compareTo(price) <= 0) {
            return null;
        }
        return mrp.subtract(price).multiply(HUNDRED).divide(mrp, 0, RoundingMode.FLOOR).intValueExact();
    }

    private static CategoryRefResponse categoryRef(String categoryId, Category category) {
        return category == null ? new CategoryRefResponse(categoryId, null, null) : CategoryMapper.toRef(category);
    }

    private static String primaryImageUrl(Product product) {
        return product.primaryImage().map(ProductImage::url).orElse(null);
    }

    private static List<ProductAttributeResponse> attributes(Product product) {
        return product.attributes().stream()
                .sorted(Comparator.comparing(ProductAttribute::name, String.CASE_INSENSITIVE_ORDER))
                .map(attribute -> new ProductAttributeResponse(attribute.name(), attribute.value()))
                .toList();
    }
}
