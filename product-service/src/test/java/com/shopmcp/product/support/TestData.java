package com.shopmcp.product.support;

import com.shopmcp.product.client.dto.VendorSummaryDto;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductAttribute;
import com.shopmcp.product.entity.ProductImage;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

public final class TestData {

    public static final Instant NOW = Instant.parse("2026-10-14T10:15:30.123Z");
    public static final String VENDOR_A = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    public static final String VENDOR_B = "1b4e28ba-2fa1-41d2-883f-0016d3cca427";
    public static final String USER_A = "11111111-1111-4111-8111-111111111111";
    public static final String USER_B = "22222222-2222-4222-8222-222222222222";
    public static final String ELECTRONICS = "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60";
    public static final String AUDIO = "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42";
    public static final String WEARABLES = "a4c71e92-3b5d-4f60-8e1a-2c9d7b6f0e13";
    public static final String PRODUCT_ID = "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f";

    public static final ProductProperties.Wishlist WISHLIST = new ProductProperties.Wishlist(200,
            Duration.ofHours(24), 2, 2);

    private TestData() {
    }

    public static CurrentUser vendorUser(String userId) {
        return new CurrentUser(userId, "vendor@example.com", "Vendor", Set.of("USER", "VENDOR"),
                Set.of("store:manage"));
    }

    public static CurrentUser customer(String userId) {
        return new CurrentUser(userId, "customer@example.com", "Customer", Set.of("USER"), Set.of());
    }

    public static CurrentUser moderator() {
        return new CurrentUser("33333333-3333-4333-8333-333333333333", "moderator@example.com", "Moderator",
                Set.of("ADMIN"), Set.of("products:moderate", "reviews:moderate"));
    }

    public static VendorSummaryDto vendor(String vendorId, String userId, String status) {
        return new VendorSummaryDto(vendorId, userId, "Acme Audio", status);
    }

    public static Category topLevel(String id, String name, String slug) {
        return new Category(id, null, name, slug, null, 1, true, NOW, NOW);
    }

    public static Category child(String id, String parentId, String name, String slug) {
        return new Category(id, parentId, name, slug, null, 1, true, NOW, NOW);
    }

    public static Product product(String id, String vendorId, String categoryId) {
        return new Product(id, vendorId, categoryId, "ACME-EB-141", "boAt Airdopes 141", "boat-airdopes-141-9f1c2d",
                "TWS earbuds", "boAt", new BigDecimal("1299.00"), new BigDecimal("4490.00"), "INR",
                ProductStatus.ACTIVE, true, false, List.of(new ProductAttribute("Color", "Bold Black")), List.of(), 0L,
                NOW, NOW, ProductRating.NONE);
    }

    public static Review review(String userId, Product product, int rating) {
        return new Review(Review.idOf(userId, product.id()), product.id(), product.vendorId(), product.name(), userId,
                "Asha", rating, "Good", "Clear sound", ReviewStatus.VISIBLE, null, NOW, NOW);
    }

    public static ProductImage image(String id, boolean primary, int displayOrder) {
        return new ProductImage(id, "products/" + id + ".jpg", "sha-" + id, "https://raw.example/" + id + ".jpg",
                "image/jpeg", 1024, null, primary, displayOrder, NOW, NOW);
    }

    public static byte[] jpegBytes() {
        return new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46};
    }
}
