package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.USER_B;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.dto.request.ReviewSearchCriteria;
import com.shopmcp.product.dto.request.UpdateReviewStatusRequest;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.repository.ReviewFilter;
import com.shopmcp.product.repository.ReviewRepository;
import com.shopmcp.product.support.TestData;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ReviewModerationServiceTest {

    @Mock
    private ReviewRepository reviewRepository;

    @Mock
    private VendorContextService vendorContextService;

    @Mock
    private ReviewEvents reviewEvents;

    private final Review review = TestData.review(USER_A, TestData.product(PRODUCT_ID, VENDOR_A, AUDIO), 1);
    private ReviewModerationService service;

    @BeforeEach
    void setUp() {
        service = new ReviewModerationService(reviewRepository, vendorContextService, reviewEvents,
                new TimeSource(Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    @Test
    void moderatorSeesEveryStoreIncludingTheAuthor() {
        ReviewFilter filter = new ReviewFilter(null, null, null, null);
        givenPage(filter);

        StepVerifier.create(service.list(TestData.moderator(), criteria(null)))
                .assertNext(page -> assertThat(page.content().getFirst().userId()).isEqualTo(USER_A))
                .verifyComplete();
    }

    @Test
    void ownerSeesOnlyTheirStoreWithoutTheAuthorId() {
        when(vendorContextService.requireApprovedVendor(any()))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_B, "APPROVED")));
        givenPage(new ReviewFilter(null, VENDOR_A, null, null));

        StepVerifier.create(service.list(TestData.vendorUser(USER_B), criteria(null)))
                .assertNext(page -> assertThat(page.content().getFirst().userId()).isNull())
                .verifyComplete();
        StepVerifier.create(service.list(TestData.vendorUser(USER_B), criteria(VENDOR_A)))
                .expectError(ValidationException.class).verify();
    }

    @Test
    void hidingNeedsAReasonAndRefreshesTheRating() {
        when(reviewRepository.update(eq(review.id()), any())).thenAnswer(call -> {
            UnaryOperator<Review> change = call.getArgument(1);
            return Mono.just(change.apply(review));
        });
        when(reviewEvents.ratingChanged(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(TestData.moderator(), review.id(),
                        new UpdateReviewStatusRequest(ReviewStatus.HIDDEN, " ")))
                .expectError(ValidationException.class).verify();
        StepVerifier.create(service.changeStatus(TestData.moderator(), review.id(),
                        new UpdateReviewStatusRequest(ReviewStatus.HIDDEN, "Abusive")))
                .assertNext(hidden -> {
                    assertThat(hidden.status()).isEqualTo("HIDDEN");
                    assertThat(hidden.hiddenReason()).isEqualTo("Abusive");
                })
                .verifyComplete();
        verify(reviewEvents).ratingChanged(any());
    }

    private void givenPage(ReviewFilter filter) {
        when(reviewRepository.search(eq(filter), any())).thenReturn(Flux.just(review));
        when(reviewRepository.count(filter)).thenReturn(Mono.just(1L));
    }

    private static ReviewSearchCriteria criteria(String vendorId) {
        return new ReviewSearchCriteria(vendorId, null, null, null, null, null);
    }
}
