package com.shopmcp.product.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;

final class CategoryDocuments {

    static final String ID = "id";
    static final String PARENT_ID = "parentId";
    static final String NAME = "name";
    static final String SLUG = "slug";
    static final String DESCRIPTION = "description";
    static final String DISPLAY_ORDER = "displayOrder";
    static final String ACTIVE = "active";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String GUARD_CATEGORY_ID = "categoryId";

    private CategoryDocuments() {
    }

    static Map<String, Object> toDocument(Category category) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, category.id());
        document.put(PARENT_ID, category.parentId());
        document.put(NAME, category.name());
        document.put(SLUG, category.slug());
        document.put(DESCRIPTION, category.description());
        document.put(DISPLAY_ORDER, category.displayOrder());
        document.put(ACTIVE, category.active());
        document.put(CREATED_AT, FirestoreValues.timestamp(category.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(category.updatedAt()));
        return document;
    }

    static Map<String, Object> toGuard(Category category) {
        return Map.of(GUARD_CATEGORY_ID, category.id());
    }

    static Category fromSnapshot(DocumentSnapshot snapshot) {
        return new Category(snapshot.getString(ID),
                snapshot.getString(PARENT_ID),
                snapshot.getString(NAME),
                snapshot.getString(SLUG),
                snapshot.getString(DESCRIPTION),
                FirestoreValues.integer(snapshot, DISPLAY_ORDER),
                FirestoreValues.bool(snapshot, ACTIVE),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }
}
