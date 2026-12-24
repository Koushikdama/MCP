package com.shopmcp.product.repository;

import com.google.cloud.firestore.AggregateField;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ReviewAlreadyExistsException;
import com.shopmcp.product.repository.support.FirestoreReactive;
import com.shopmcp.product.web.PageQuery;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class ReviewRepository {

    static final String COLLECTION = "reviews";
    private static final int REVIEW_INDEX = 0;
    private static final int PRODUCT_INDEX = 1;
    private static final AggregateField.SumAggregateField RATING_SUM = AggregateField.sum(ReviewDocuments.RATING);

    private final Firestore firestore;

    public ReviewRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Review> findById(String reviewId) {
        return FirestoreReactive.existing(() -> reviews().document(reviewId).get())
                .map(ReviewDocuments::fromSnapshot);
    }

    public Mono<Review> create(Review review) {
        DocumentReference reference = reviews().document(review.id());
        DocumentReference product = product(review.productId());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.getAll(reference, product)).map(snapshots -> {
                            if (snapshots.get(REVIEW_INDEX).exists()) {
                                throw new ReviewAlreadyExistsException();
                            }
                            if (!snapshots.get(PRODUCT_INDEX).exists()) {
                                throw new ProductNotFoundException(review.productId());
                            }
                            transaction.create(reference, ReviewDocuments.toDocument(review));
                            changeRating(transaction, snapshots.get(PRODUCT_INDEX), ProductRating.NONE,
                                    review.contribution());
                            return review;
                        }))
                .onErrorMap(FirestoreErrors::isAlreadyExists, error -> new ReviewAlreadyExistsException())
                .onErrorMap(FirestoreErrors::unwrap);
    }

    public Mono<Review> update(String reviewId, UnaryOperator<Review> change) {
        return change(reviewId, (transaction, current) -> {
            Review updated = change.apply(current);
            transaction.set(reviews().document(reviewId), ReviewDocuments.toDocument(updated));
            return new Change(updated, updated.contribution());
        });
    }

    public Mono<Review> delete(String reviewId, Consumer<Review> guard) {
        return change(reviewId, (transaction, current) -> {
            guard.accept(current);
            transaction.delete(reviews().document(reviewId));
            return new Change(current, ProductRating.NONE);
        });
    }

    public Flux<Review> search(ReviewFilter filter, PageQuery page) {
        Query query = filtered(filter)
                .orderBy(ReviewDocuments.CREATED_AT, Query.Direction.DESCENDING)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(ReviewDocuments::fromSnapshot);
    }

    public Mono<Long> count(ReviewFilter filter) {
        return FirestoreReactive.count(filtered(filter));
    }

    public Mono<ProductRating> visibleRatingOfVendor(String vendorId) {
        Query query = filtered(new ReviewFilter(null, vendorId, ReviewStatus.VISIBLE, null));
        return FirestoreReactive.mono(() -> query.aggregate(AggregateField.count(), RATING_SUM).get())
                .map(result -> new ProductRating(result.get(RATING_SUM) instanceof Number sum ? sum.longValue() : 0L,
                        result.getCount()));
    }

    private Mono<Review> change(String reviewId, BiFunction<Transaction, Review, Change> operation) {
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reviews().document(reviewId)))
                                .filter(DocumentSnapshot::exists)
                                .map(ReviewDocuments::fromSnapshot)
                                .flatMap(current -> FirestoreReactive
                                        .mono(() -> transaction.get(product(current.productId())))
                                        .map(product -> {
                                            Change change = operation.apply(transaction, current);
                                            changeRating(transaction, product, current.contribution(),
                                                    change.contribution());
                                            return change.review();
                                        })))
                .onErrorMap(FirestoreErrors::unwrap);
    }

    private static void changeRating(Transaction transaction, DocumentSnapshot product, ProductRating before,
                                     ProductRating after) {
        if (product.exists() && !before.equals(after)) {
            transaction.update(product.getReference(), ProductDocuments.ratingDocument(
                    ProductDocuments.rating(product).minus(before).plus(after)));
        }
    }

    private Query filtered(ReviewFilter filter) {
        Query query = reviews();
        if (filter.productId() != null) {
            query = query.whereEqualTo(ReviewDocuments.PRODUCT_ID, filter.productId());
        }
        if (filter.vendorId() != null) {
            query = query.whereEqualTo(ReviewDocuments.VENDOR_ID, filter.vendorId());
        }
        if (filter.status() != null) {
            query = query.whereEqualTo(ReviewDocuments.STATUS, filter.status().name());
        }
        if (filter.rating() != null) {
            query = query.whereEqualTo(ReviewDocuments.RATING, filter.rating());
        }
        return query;
    }

    private DocumentReference product(String productId) {
        return firestore.collection(ProductRepository.COLLECTION).document(productId);
    }

    private CollectionReference reviews() {
        return firestore.collection(COLLECTION);
    }

    private record Change(Review review, ProductRating contribution) {
    }
}
