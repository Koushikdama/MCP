package com.shopmcp.product.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.repository.support.FirestoreReactive;
import java.util.Collection;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class CategoryRepository {

    public static final String SLUG_CONSTRAINT = "uniq_category_slugs";
    static final String COLLECTION = "categories";

    private final Firestore firestore;

    public CategoryRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Category> findById(String categoryId) {
        return FirestoreReactive.existing(() -> categories().document(categoryId).get())
                .map(CategoryDocuments::fromSnapshot);
    }

    public Flux<Category> findAll() {
        return FirestoreReactive.documents(categories()).map(CategoryDocuments::fromSnapshot);
    }

    public Flux<Category> findAllById(Collection<String> categoryIds) {
        if (categoryIds.isEmpty()) {
            return Flux.empty();
        }
        DocumentReference[] references = categoryIds.stream().distinct()
                .map(categories()::document)
                .toArray(DocumentReference[]::new);
        return FirestoreReactive.mono(() -> firestore.getAll(references))
                .flatMapIterable(snapshots -> snapshots)
                .filter(DocumentSnapshot::exists)
                .map(CategoryDocuments::fromSnapshot);
    }

    public Flux<Category> findByParentId(String parentId) {
        return FirestoreReactive.documents(categories().whereEqualTo(CategoryDocuments.PARENT_ID, parentId))
                .map(CategoryDocuments::fromSnapshot);
    }

    public Mono<Boolean> existsByParentId(String parentId) {
        return FirestoreReactive.documents(categories().whereEqualTo(CategoryDocuments.PARENT_ID, parentId).limit(1))
                .hasElements();
    }

    public Mono<String> findSlugOwner(String slug) {
        return FirestoreReactive.existing(() -> slugGuard(slug).get())
                .mapNotNull(guard -> guard.getString(CategoryDocuments.GUARD_CATEGORY_ID));
    }

    public Mono<Category> create(Category category) {
        DocumentReference guard = slugGuard(category.slug());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(guard)).map(existing -> {
                            requireFree(existing, category);
                            transaction.create(guard, CategoryDocuments.toGuard(category));
                            transaction.create(categories().document(category.id()),
                                    CategoryDocuments.toDocument(category));
                            return category;
                        }))
                .onErrorMap(FirestoreErrors::isAlreadyExists, error -> new UniqueConstraintViolationException(
                        SLUG_CONSTRAINT))
                .onErrorMap(FirestoreErrors::unwrap);
    }

    public Mono<Category> update(Category category, String previousSlug) {
        DocumentReference guard = slugGuard(category.slug());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(guard)).map(existing -> {
                            requireFree(existing, category);
                            if (!category.slug().equals(previousSlug)) {
                                transaction.delete(slugGuard(previousSlug));
                            }
                            if (!existing.exists()) {
                                transaction.create(guard, CategoryDocuments.toGuard(category));
                            }
                            transaction.set(categories().document(category.id()),
                                    CategoryDocuments.toDocument(category));
                            return category;
                        }))
                .onErrorMap(FirestoreErrors::isAlreadyExists, error -> new UniqueConstraintViolationException(
                        SLUG_CONSTRAINT))
                .onErrorMap(FirestoreErrors::unwrap);
    }

    public Mono<Void> delete(Category category) {
        return FirestoreReactive.transaction(firestore, transaction -> deleteIn(transaction, category))
                .onErrorMap(FirestoreErrors::unwrap)
                .then();
    }

    private Mono<Boolean> deleteIn(Transaction transaction, Category category) {
        transaction.delete(categories().document(category.id()));
        transaction.delete(slugGuard(category.slug()));
        return Mono.just(Boolean.TRUE);
    }

    private static void requireFree(DocumentSnapshot guard, Category category) {
        if (guard.exists() && !category.id().equals(guard.getString(CategoryDocuments.GUARD_CATEGORY_ID))) {
            throw new UniqueConstraintViolationException(SLUG_CONSTRAINT);
        }
    }

    private DocumentReference slugGuard(String slug) {
        return firestore.collection(SLUG_CONSTRAINT).document(slug);
    }

    private CollectionReference categories() {
        return firestore.collection(COLLECTION);
    }
}
