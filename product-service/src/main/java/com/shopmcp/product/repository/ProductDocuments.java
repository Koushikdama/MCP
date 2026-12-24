package com.shopmcp.product.repository;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductAttribute;
import com.shopmcp.product.entity.ProductImage;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.repository.support.FirestoreValues;
import com.shopmcp.product.util.SearchTokens;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class ProductDocuments {

    static final String ID = "id";
    static final String VENDOR_ID = "vendorId";
    static final String CATEGORY_ID = "categoryId";
    static final String SKU = "sku";
    static final String NAME = "name";
    static final String NAME_SORT = "nameSort";
    static final String SLUG = "slug";
    static final String DESCRIPTION = "description";
    static final String BRAND = "brand";
    static final String PRICE_MINOR = "priceMinor";
    static final String MRP_MINOR = "mrpMinor";
    static final String CURRENCY = "currency";
    static final String STATUS = "status";
    static final String VENDOR_ACTIVE = "vendorActive";
    static final String DEACTIVATED_BY_ADMIN = "deactivatedByAdmin";
    static final String ATTRIBUTES = "attributes";
    static final String IMAGES = "images";
    static final String SEARCH_TOKENS = "searchTokens";
    static final String MANAGEMENT_TOKENS = "managementTokens";
    static final String VERSION = "version";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String RATING_SUM = "ratingSum";
    static final String RATING_COUNT = "ratingCount";
    static final String GUARD_PRODUCT_ID = "productId";

    private static final String ATTRIBUTE_NAME = "name";
    private static final String ATTRIBUTE_VALUE = "value";
    private static final String IMAGE_ID = "id";
    private static final String IMAGE_GITHUB_PATH = "githubPath";
    private static final String IMAGE_GITHUB_SHA = "githubSha";
    private static final String IMAGE_URL = "url";
    private static final String IMAGE_CONTENT_TYPE = "contentType";
    private static final String IMAGE_SIZE_BYTES = "sizeBytes";
    private static final String IMAGE_ALT_TEXT = "altText";
    private static final String IMAGE_PRIMARY = "primary";
    private static final String IMAGE_DISPLAY_ORDER = "displayOrder";
    private static final String IMAGE_CREATED_AT = "createdAt";
    private static final String IMAGE_UPDATED_AT = "updatedAt";

    private ProductDocuments() {
    }

    static Map<String, Object> toDocument(Product product) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, product.id());
        document.put(VENDOR_ID, product.vendorId());
        document.put(CATEGORY_ID, product.categoryId());
        document.put(SKU, product.sku());
        document.put(NAME, product.name());
        document.put(NAME_SORT, SearchTokens.normalize(product.name()));
        document.put(SLUG, product.slug());
        document.put(DESCRIPTION, product.description());
        document.put(BRAND, product.brand());
        document.put(PRICE_MINOR, FirestoreValues.minorUnits(product.price()));
        document.put(MRP_MINOR, FirestoreValues.minorUnits(product.mrp()));
        document.put(CURRENCY, product.currency());
        document.put(STATUS, product.status().name());
        document.put(VENDOR_ACTIVE, product.vendorActive());
        document.put(DEACTIVATED_BY_ADMIN, product.deactivatedByAdmin());
        document.put(ATTRIBUTES, product.attributes().stream().map(ProductDocuments::attributeDocument).toList());
        document.put(IMAGES, product.images().stream().map(ProductDocuments::imageDocument).toList());
        document.put(SEARCH_TOKENS, SearchTokens.tokenize(product.name(), product.brand(), product.description()));
        document.put(MANAGEMENT_TOKENS, SearchTokens.tokenize(product.name(), product.brand(), product.sku()));
        document.put(VERSION, product.version());
        document.put(CREATED_AT, FirestoreValues.timestamp(product.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(product.updatedAt()));
        document.putAll(ratingDocument(product.rating()));
        return document;
    }

    static Map<String, Object> ratingDocument(ProductRating rating) {
        return Map.of(RATING_SUM, rating.sum(), RATING_COUNT, rating.count());
    }

    static ProductRating rating(DocumentSnapshot snapshot) {
        return new ProductRating(FirestoreValues.longValue(snapshot, RATING_SUM),
                FirestoreValues.longValue(snapshot, RATING_COUNT));
    }

    static Map<String, Object> toGuard(Product product) {
        return Map.of(GUARD_PRODUCT_ID, product.id());
    }

    static Product fromSnapshot(DocumentSnapshot snapshot) {
        return new Product(snapshot.getString(ID),
                snapshot.getString(VENDOR_ID),
                snapshot.getString(CATEGORY_ID),
                snapshot.getString(SKU),
                snapshot.getString(NAME),
                snapshot.getString(SLUG),
                snapshot.getString(DESCRIPTION),
                snapshot.getString(BRAND),
                FirestoreValues.money(snapshot, PRICE_MINOR),
                FirestoreValues.money(snapshot, MRP_MINOR),
                snapshot.getString(CURRENCY),
                FirestoreValues.enumValue(snapshot, STATUS, ProductStatus.class),
                FirestoreValues.bool(snapshot, VENDOR_ACTIVE),
                FirestoreValues.bool(snapshot, DEACTIVATED_BY_ADMIN),
                maps(snapshot.get(ATTRIBUTES)).stream().map(ProductDocuments::attribute).toList(),
                maps(snapshot.get(IMAGES)).stream().map(ProductDocuments::image).toList(),
                FirestoreValues.longValue(snapshot, VERSION),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT),
                rating(snapshot));
    }

    private static Map<String, Object> attributeDocument(ProductAttribute attribute) {
        return Map.of(ATTRIBUTE_NAME, attribute.name(), ATTRIBUTE_VALUE, attribute.value());
    }

    private static Map<String, Object> imageDocument(ProductImage image) {
        Map<String, Object> document = new HashMap<>();
        document.put(IMAGE_ID, image.id());
        document.put(IMAGE_GITHUB_PATH, image.githubPath());
        document.put(IMAGE_GITHUB_SHA, image.githubSha());
        document.put(IMAGE_URL, image.url());
        document.put(IMAGE_CONTENT_TYPE, image.contentType());
        document.put(IMAGE_SIZE_BYTES, image.sizeBytes());
        document.put(IMAGE_ALT_TEXT, image.altText());
        document.put(IMAGE_PRIMARY, image.primary());
        document.put(IMAGE_DISPLAY_ORDER, image.displayOrder());
        document.put(IMAGE_CREATED_AT, FirestoreValues.timestamp(image.createdAt()));
        document.put(IMAGE_UPDATED_AT, FirestoreValues.timestamp(image.updatedAt()));
        return document;
    }

    private static ProductAttribute attribute(Map<String, Object> document) {
        return new ProductAttribute(string(document, ATTRIBUTE_NAME), string(document, ATTRIBUTE_VALUE));
    }

    private static ProductImage image(Map<String, Object> document) {
        return new ProductImage(string(document, IMAGE_ID),
                string(document, IMAGE_GITHUB_PATH),
                string(document, IMAGE_GITHUB_SHA),
                string(document, IMAGE_URL),
                string(document, IMAGE_CONTENT_TYPE),
                number(document, IMAGE_SIZE_BYTES),
                string(document, IMAGE_ALT_TEXT),
                Boolean.TRUE.equals(document.get(IMAGE_PRIMARY)),
                Math.toIntExact(number(document, IMAGE_DISPLAY_ORDER)),
                instant(document, IMAGE_CREATED_AT),
                instant(document, IMAGE_UPDATED_AT));
    }

    private static List<Map<String, Object>> maps(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(Map.class::isInstance)
                .map(ProductDocuments::castMap)
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    private static String string(Map<String, Object> document, String field) {
        Object value = document.get(field);
        return value == null ? null : Objects.toString(value);
    }

    private static long number(Map<String, Object> document, String field) {
        return document.get(field) instanceof Number number ? number.longValue() : 0L;
    }

    private static Instant instant(Map<String, Object> document, String field) {
        return document.get(field) instanceof Timestamp timestamp
                ? Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos())
                : null;
    }
}
