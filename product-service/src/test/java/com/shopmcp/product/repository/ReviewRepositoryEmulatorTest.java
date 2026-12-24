package com.shopmcp.product.repository;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.USER_B;
import static com.shopmcp.product.support.TestData.VENDOR_A;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ReviewAlreadyExistsException;
import com.shopmcp.product.exception.ReviewHiddenException;
import com.shopmcp.product.support.EmulatorSupport;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.util.Ids;
import com.shopmcp.product.web.PageQuery;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorSupport.EMULATOR_HOST_VARIABLE, matches = ".+")
class ReviewRepositoryEmulatorTest {

    private static final String PROJECT_ID = "demo-review-repository";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final PageQuery FIRST_PAGE = PageQuery.of(0, 20);
    private static Firestore firestore;

    private final ProductRepository products = new ProductRepository(firestore);
    private final ReviewRepository reviews = new ReviewRepository(firestore);

    @BeforeAll
    static void connect() {
        firestore = EmulatorSupport.connect(PROJECT_ID);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void clear() throws Exception {
        EmulatorSupport.clear(PROJECT_ID);
    }

    @Test
    void ratingFollowsCreateEditHideShowAndDelete() {
        Product product = savedProduct();
        Review first = TestData.review(USER_A, product, 5);
        Review second = TestData.review(USER_B, product, 2);
        run(reviews.create(first));
        run(reviews.create(second));
        assertRating(product, 7, 2);

        run(reviews.update(second.id(), review -> review.withContent(4, null, null, NOW.plusSeconds(1))));
        assertRating(product, 9, 2);
        run(reviews.update(first.id(), review -> review.withStatus(ReviewStatus.HIDDEN, "Abusive", NOW)));
        assertRating(product, 4, 1);
        run(reviews.update(first.id(), review -> review.withContent(1, null, null, NOW)));
        assertRating(product, 4, 1);
        run(reviews.update(first.id(), review -> review.withStatus(ReviewStatus.HIDDEN, "Again", NOW)));
        assertRating(product, 4, 1);
        run(reviews.update(first.id(), review -> review.withStatus(ReviewStatus.VISIBLE, null, NOW)));
        assertRating(product, 5, 2);
        run(reviews.delete(second.id(), review -> { }));
        assertRating(product, 1, 1);

        StepVerifier.create(reviews.visibleRatingOfVendor(VENDOR_A))
                .expectNext(new ProductRating(1, 1)).expectComplete().verify(TIMEOUT);
        StepVerifier.create(reviews.visibleRatingOfVendor(Ids.newId()))
                .expectNext(ProductRating.NONE).expectComplete().verify(TIMEOUT);
    }

    @Test
    void concurrentCreatesKeepOneReviewPerCustomer() {
        Product product = savedProduct();

        StepVerifier.create(Flux.range(1, 4)
                        .flatMap(rating -> reviews.create(TestData.review(USER_A, product, 3)).map(saved -> true)
                                .onErrorResume(ReviewAlreadyExistsException.class, error -> Mono.just(false)))
                        .filter(Boolean::booleanValue).count())
                .expectNext(1L).expectComplete().verify(TIMEOUT);
        assertRating(product, 3, 1);
    }

    @Test
    void ratingsAndProductEditsAtTheSameTimeAreBothKept() {
        Product product = savedProduct();
        Mono<?> edits = Flux.range(0, 3)
                .concatMap(round -> products.update(product.id(),
                        current -> current.withStatus(ProductStatus.ACTIVE, NOW.plusSeconds(round))))
                .then();
        Mono<?> ratings = Flux.range(0, 4)
                .flatMap(index -> reviews.create(TestData.review(Ids.newId(), product, 4)))
                .then();

        StepVerifier.create(Mono.when(edits, ratings)).expectComplete().verify(TIMEOUT);

        assertRating(product, 16, 4);
        StepVerifier.create(products.findById(product.id()).map(Product::version))
                .expectNext(3L).expectComplete().verify(TIMEOUT);
    }

    @Test
    void refusedDeleteChangesNothingAndUnknownReviewIsEmpty() {
        Product product = savedProduct();
        Review review = TestData.review(USER_A, product, 5);
        run(reviews.create(review));

        StepVerifier.create(reviews.delete(review.id(), current -> {
                    throw new ReviewHiddenException();
                }))
                .expectError(ReviewHiddenException.class).verify(TIMEOUT);
        assertRating(product, 5, 1);
        StepVerifier.create(reviews.findById(review.id())).expectNext(review).expectComplete().verify(TIMEOUT);
        StepVerifier.create(reviews.update(Ids.newId(), current -> current)).expectComplete().verify(TIMEOUT);
    }

    @Test
    void reviewOfUnknownProductIsRejected() {
        StepVerifier.create(reviews.create(TestData.review(USER_A,
                        TestData.product(Ids.newId(), VENDOR_A, AUDIO), 5)))
                .expectError(ProductNotFoundException.class).verify(TIMEOUT);
    }

    @Test
    void searchFiltersAndSortsNewestFirst() {
        Product product = savedProduct();
        Review older = TestData.review(USER_A, product, 5);
        Review newer = TestData.review(USER_B, product, 4);
        run(reviews.create(older));
        run(reviews.create(new Review(newer.id(), newer.productId(), newer.vendorId(), newer.productName(),
                newer.userId(), newer.authorName(), 4, null, null, ReviewStatus.VISIBLE, null, NOW.plusSeconds(60),
                NOW.plusSeconds(60))));

        StepVerifier.create(reviews.search(ReviewFilter.visibleOf(product.id(), null), FIRST_PAGE).map(Review::id))
                .expectNext(newer.id(), older.id()).expectComplete().verify(TIMEOUT);
        StepVerifier.create(reviews.search(ReviewFilter.visibleOf(product.id(), 5), FIRST_PAGE).map(Review::id))
                .expectNext(older.id()).expectComplete().verify(TIMEOUT);
        StepVerifier.create(reviews.count(new ReviewFilter(null, VENDOR_A, ReviewStatus.HIDDEN, null)))
                .expectNext(0L).expectComplete().verify(TIMEOUT);
    }

    private Product savedProduct() {
        Product product = TestData.product(Ids.newId(), VENDOR_A, AUDIO);
        run(products.create(product));
        return product;
    }

    private void assertRating(Product product, long sum, long count) {
        StepVerifier.create(products.findById(product.id()).map(Product::rating))
                .expectNext(new ProductRating(sum, count)).expectComplete().verify(TIMEOUT);
    }

    private static void run(Mono<?> action) {
        StepVerifier.create(action.then()).expectComplete().verify(TIMEOUT);
    }
}
