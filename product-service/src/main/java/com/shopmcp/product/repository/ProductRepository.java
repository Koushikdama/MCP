package com.shopmcp.product.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.WriteBatch;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.repository.support.FirestoreReactive;
import com.shopmcp.product.repository.support.FirestoreValues;
import com.shopmcp.product.web.PageQuery;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class ProductRepository {

    public static final String SKU_CONSTRAINT = "uniq_product_skus";
    public static final String SLUG_CONSTRAINT = "uniq_product_slugs";
    public static final int MAX_IN_VALUES = 30;
    static final String COLLECTION = "products";
    private static final int MAX_BATCH_WRITES = 500;
    private static final String SKU_KEY_SEPARATOR = ":";
    private static final long VERSION_INCREMENT = 1L;

    private final Firestore firestore;

    public ProductRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Product> findById(String productId) {
        return FirestoreReactive.existing(() -> products().document(productId).get())
                .map(ProductDocuments::fromSnapshot);
    }

    public Mono<Product> findByIdAndVendorId(String productId, String vendorId) {
        return findById(productId).filter(product -> product.isOwnedBy(vendorId));
    }

    public Flux<Product> findAllById(Collection<String> productIds) {
        if (productIds.isEmpty()) {
            return Flux.empty();
        }
        DocumentReference[] references = productIds.stream().distinct()
                .map(products()::document)
                .toArray(DocumentReference[]::new);
        return FirestoreReactive.mono(() -> firestore.getAll(references))
                .flatMapIterable(snapshots -> snapshots)
                .filter(DocumentSnapshot::exists)
                .map(ProductDocuments::fromSnapshot);
    }

    public Mono<Boolean> existsByVendorIdAndSku(String vendorId, String sku) {
        return FirestoreReactive.existing(() -> skuGuard(vendorId, sku).get()).hasElement();
    }

    public Mono<Boolean> existsByCategoryId(String categoryId) {
        return FirestoreReactive.documents(products().whereEqualTo(ProductDocuments.CATEGORY_ID, categoryId)
                        .select(ProductDocuments.ID)
                        .limit(1))
                .hasElements();
    }

    public Mono<Product> create(Product product) {
        DocumentReference skuGuard = skuGuard(product.vendorId(), product.sku());
        DocumentReference slugGuard = slugGuard(product.slug());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.getAll(skuGuard, slugGuard)).map(guards -> {
                            requireFree(guards.get(0), SKU_CONSTRAINT);
                            requireFree(guards.get(1), SLUG_CONSTRAINT);
                            transaction.create(skuGuard, ProductDocuments.toGuard(product));
                            transaction.create(slugGuard, ProductDocuments.toGuard(product));
                            transaction.create(products().document(product.id()),
                                    ProductDocuments.toDocument(product));
                            return product;
                        }))
                .onErrorMap(FirestoreErrors::isAlreadyExists,
                        error -> new UniqueConstraintViolationException(SKU_CONSTRAINT))
                .onErrorMap(FirestoreErrors::unwrap);
    }

    public Mono<Product> update(String productId, UnaryOperator<Product> mutation) {
        DocumentReference reference = products().document(productId);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reference))
                                .filter(DocumentSnapshot::exists)
                                .map(ProductDocuments::fromSnapshot)
                                .map(mutation)
                                .map(updated -> {
                                    transaction.set(reference, ProductDocuments.toDocument(updated));
                                    return updated;
                                }))
                .onErrorMap(FirestoreErrors::unwrap);
    }

    public Mono<Void> delete(Product product) {
        WriteBatch batch = firestore.batch();
        batch.delete(products().document(product.id()));
        batch.delete(skuGuard(product.vendorId(), product.sku()));
        batch.delete(slugGuard(product.slug()));
        return FirestoreReactive.mono(batch::commit).then();
    }

    public Flux<Product> search(ProductFilter filter, ProductSortField sort, boolean descending, PageQuery page) {
        Query query = filtered(filter)
                .orderBy(sort.documentField(), descending ? Query.Direction.DESCENDING : Query.Direction.ASCENDING)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(ProductDocuments::fromSnapshot);
    }

    public Mono<Long> count(ProductFilter filter) {
        Query query = filtered(filter);
        return FirestoreReactive.count(filter.excludedVendorId() == null ? query : query.orderBy(rangeField(filter)));
    }

    public Mono<Long> countByStatus(String vendorId, ProductStatus status) {
        return count(ProductFilter.managed(null, List.of(), vendorId, status));
    }

    public Mono<Long> updateVendorActive(String vendorId, boolean vendorActive, Instant now) {
        Query query = products()
                .whereEqualTo(ProductDocuments.VENDOR_ID, vendorId)
                .whereEqualTo(ProductDocuments.VENDOR_ACTIVE, !vendorActive)
                .select(ProductDocuments.ID);
        Map<String, Object> changes = Map.of(
                ProductDocuments.VENDOR_ACTIVE, vendorActive,
                ProductDocuments.VERSION, FieldValue.increment(VERSION_INCREMENT),
                ProductDocuments.UPDATED_AT, FirestoreValues.timestamp(now));
        return FirestoreReactive.documents(query)
                .map(DocumentSnapshot::getReference)
                .buffer(MAX_BATCH_WRITES)
                .concatMap(references -> commitUpdates(references, changes))
                .reduce(0L, Long::sum);
    }

    private Mono<Long> commitUpdates(List<DocumentReference> references, Map<String, Object> changes) {
        WriteBatch batch = firestore.batch();
        references.forEach(reference -> batch.update(reference, changes));
        return FirestoreReactive.mono(batch::commit).thenReturn((long) references.size());
    }

    private Query filtered(ProductFilter filter) {
        Query query = products();
        if (filter.vendorId() != null) {
            query = query.whereEqualTo(ProductDocuments.VENDOR_ID, filter.vendorId());
        }
        if (filter.status() != null) {
            query = query.whereEqualTo(ProductDocuments.STATUS, filter.status().name());
        }
        if (filter.vendorActive() != null) {
            query = query.whereEqualTo(ProductDocuments.VENDOR_ACTIVE, filter.vendorActive());
        }
        if (filter.categoryIds().size() == 1) {
            query = query.whereEqualTo(ProductDocuments.CATEGORY_ID, filter.categoryIds().getFirst());
        } else if (!filter.categoryIds().isEmpty()) {
            query = query.whereIn(ProductDocuments.CATEGORY_ID, List.copyOf(filter.categoryIds()));
        }
        if (filter.token() != null) {
            query = query.whereArrayContains(tokenField(filter.tokenScope()), filter.token());
        }
        if (filter.minPriceMinor() != null) {
            query = query.whereGreaterThanOrEqualTo(ProductDocuments.PRICE_MINOR, filter.minPriceMinor());
        }
        if (filter.maxPriceMinor() != null) {
            query = query.whereLessThanOrEqualTo(ProductDocuments.PRICE_MINOR, filter.maxPriceMinor());
        }
        if (filter.createdFrom() != null) {
            query = query.whereGreaterThanOrEqualTo(ProductDocuments.CREATED_AT,
                    FirestoreValues.timestamp(filter.createdFrom()));
        }
        if (filter.createdTo() != null) {
            query = query.whereLessThan(ProductDocuments.CREATED_AT, FirestoreValues.timestamp(filter.createdTo()));
        }
        if (filter.excludedVendorId() != null) {
            query = query.whereNotEqualTo(ProductDocuments.VENDOR_ID, filter.excludedVendorId());
        }
        return query;
    }

    private static String rangeField(ProductFilter filter) {
        return filter.hasPriceRange() ? ProductDocuments.PRICE_MINOR : ProductDocuments.CREATED_AT;
    }

    private static String tokenField(ProductFilter.TokenScope scope) {
        return scope == ProductFilter.TokenScope.MANAGEMENT
                ? ProductDocuments.MANAGEMENT_TOKENS
                : ProductDocuments.SEARCH_TOKENS;
    }

    private static void requireFree(DocumentSnapshot guard, String constraint) {
        if (guard.exists()) {
            throw new UniqueConstraintViolationException(constraint);
        }
    }

    private DocumentReference skuGuard(String vendorId, String sku) {
        return firestore.collection(SKU_CONSTRAINT).document(vendorId + SKU_KEY_SEPARATOR + sku);
    }

    private DocumentReference slugGuard(String slug) {
        return firestore.collection(SLUG_CONSTRAINT).document(slug);
    }

    private CollectionReference products() {
        return firestore.collection(COLLECTION);
    }
}
