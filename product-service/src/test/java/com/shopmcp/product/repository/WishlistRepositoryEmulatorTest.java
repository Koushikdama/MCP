package com.shopmcp.product.repository;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.USER_B;
import static com.shopmcp.product.support.TestData.VENDOR_A;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.exception.WishlistFullException;
import com.shopmcp.product.support.EmulatorSupport;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.util.Ids;
import com.shopmcp.product.web.PageQuery;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorSupport.EMULATOR_HOST_VARIABLE, matches = ".+")
class WishlistRepositoryEmulatorTest {

    private static final String PROJECT_ID = "demo-wishlist-repository";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final PageQuery FIRST_PAGE = PageQuery.of(0, 20);
    private static Firestore firestore;

    private final WishlistRepository wishlist = new WishlistRepository(firestore);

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
    void addIsIdempotentAndLimited() {
        WishlistItem first = item(USER_A, 0);
        StepVerifier.create(wishlist.add(first, 2)).expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.add(first, 2)).expectNext(false).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.add(item(USER_A, 1), 2)).expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.add(item(USER_A, 2), 2))
                .expectError(WishlistFullException.class).verify(TIMEOUT);
        StepVerifier.create(wishlist.add(first, 2)).expectNext(false).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.add(item(USER_B, 0), 2)).expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.countByUser(USER_A)).expectNext(2L).expectComplete().verify(TIMEOUT);
    }

    @Test
    void listsNewestFirstAndDeletesRepeatedly() {
        WishlistItem older = item(USER_A, 0);
        WishlistItem newer = item(USER_A, 5);
        StepVerifier.create(wishlist.add(older, 10).then(wishlist.add(newer, 10)))
                .expectNext(true).expectComplete().verify(TIMEOUT);

        StepVerifier.create(wishlist.findByUser(USER_A, FIRST_PAGE))
                .expectNext(newer, older).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.delete(newer.id()).then(wishlist.delete(newer.id())))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.findByUser(USER_A, FIRST_PAGE))
                .expectNext(older).expectComplete().verify(TIMEOUT);
    }

    @Test
    void pagesThroughEveryCustomerOfAProduct() {
        Product product = TestData.product(Ids.newId(), VENDOR_A, AUDIO);
        List<String> ids = IntStream.range(0, 3)
                .mapToObj(index -> WishlistItem.of(Ids.newId(), product, NOW))
                .peek(item -> wishlist.add(item, 10).block(TIMEOUT))
                .map(WishlistItem::id)
                .sorted()
                .toList();

        StepVerifier.create(wishlist.findByProduct(product.id(), null, 2).map(WishlistItem::id))
                .expectNext(ids.get(0), ids.get(1)).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.findByProduct(product.id(), ids.get(1), 2).map(WishlistItem::id))
                .expectNext(ids.get(2)).expectComplete().verify(TIMEOUT);
    }

    @Test
    void notificationIsClaimedOnceUntilTheWaitIsOverOrItIsReleased() {
        WishlistItem item = item(USER_A, 0);
        Instant dayAgo = NOW.minus(Duration.ofHours(24));
        StepVerifier.create(wishlist.add(item, 10)).expectNext(true).expectComplete().verify(TIMEOUT);

        StepVerifier.create(Flux.range(0, 3)
                        .flatMap(attempt -> wishlist.claimNotification(item.id(), dayAgo, NOW))
                        .filter(Boolean::booleanValue).count())
                .expectNext(1L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.claimNotification(item.id(), NOW, NOW.plus(Duration.ofHours(24))))
                .expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.releaseNotification(item, NOW.plus(Duration.ofHours(24)))
                        .then(wishlist.findById(item.id())))
                .expectNext(item).expectComplete().verify(TIMEOUT);
        StepVerifier.create(wishlist.claimNotification(Ids.newId(), dayAgo, NOW))
                .expectNext(false).expectComplete().verify(TIMEOUT);
    }

    private static WishlistItem item(String userId, int secondsAfterNow) {
        return WishlistItem.of(userId, TestData.product(Ids.newId(), VENDOR_A, AUDIO),
                NOW.plusSeconds(secondsAfterNow));
    }
}
