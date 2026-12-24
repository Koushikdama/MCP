package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.OrderClient;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.DeliveryDto;
import com.shopmcp.product.dto.request.ReviewRequest;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ReviewNotAllowedException;
import com.shopmcp.product.exception.ReviewNotFoundException;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.ReviewRepository;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.web.PageQuery;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ReviewServiceTest {

    private static final ReviewRequest REQUEST = new ReviewRequest(4, " Solid ", "  ");

    @Mock
    private ReviewRepository reviewRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private OrderClient orderClient;

    @Mock
    private VendorClient vendorClient;

    @Mock
    private ReviewEvents reviewEvents;

    private final Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
    private ReviewService service;

    @BeforeEach
    void setUp() {
        service = new ReviewService(reviewRepository, productRepository, orderClient, vendorClient, reviewEvents,
                new TimeSource(Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    @Test
    void deliveredCustomerCreatesAVisibleReviewWithFirstNameOnly() {
        CurrentUser user = new CurrentUser(USER_A, "asha@example.com", "Asha Rao", Set.of("USER"), Set.of());
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(orderClient.findDelivery(USER_A, PRODUCT_ID)).thenReturn(Mono.just(new DeliveryDto(true, NOW)));
        when(reviewRepository.create(any())).thenAnswer(call -> Mono.just(call.getArgument(0)));
        when(reviewEvents.created(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.create(user, PRODUCT_ID, REQUEST))
                .assertNext(review -> {
                    assertThat(review.authorName()).isEqualTo("Asha");
                    assertThat(review.title()).isEqualTo("Solid");
                    assertThat(review.comment()).isNull();
                    assertThat(review.status()).isEqualTo("VISIBLE");
                    assertThat(review.userId()).isNull();
                })
                .verifyComplete();
    }

    @Test
    void customerWithoutDeliveryIsRefused() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(orderClient.findDelivery(USER_A, PRODUCT_ID)).thenReturn(Mono.just(new DeliveryDto(false, null)));

        StepVerifier.create(service.create(TestData.customer(USER_A), PRODUCT_ID, REQUEST))
                .expectError(ReviewNotAllowedException.class).verify();
        verify(reviewRepository, never()).create(any());
    }

    @Test
    void ownProductIsRefusedWithoutAskingForOrders() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(vendorClient.findByUserId(USER_A))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));

        StepVerifier.create(service.create(TestData.vendorUser(USER_A), PRODUCT_ID, REQUEST))
                .expectError(ReviewNotAllowedException.class).verify();
        verify(orderClient, never()).findDelivery(any(), any());
    }

    @Test
    void orderServiceOutageIsReported() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(orderClient.findDelivery(USER_A, PRODUCT_ID)).thenReturn(
                Mono.error(new DownstreamUnavailableException("order-service", new RuntimeException())));

        StepVerifier.create(service.create(TestData.customer(USER_A), PRODUCT_ID, REQUEST))
                .expectError(DownstreamUnavailableException.class).verify();
    }

    @Test
    void hiddenProductCannotBeReviewedOrListed() {
        when(productRepository.findById(PRODUCT_ID))
                .thenReturn(Mono.just(product.withStatus(ProductStatus.INACTIVE, NOW)));

        StepVerifier.create(service.create(TestData.customer(USER_A), PRODUCT_ID, REQUEST))
                .expectError(ProductNotFoundException.class).verify();
        StepVerifier.create(service.listPublic(PRODUCT_ID, null, PageQuery.of(0, 20)))
                .expectError(ProductNotFoundException.class).verify();
    }

    @Test
    void publicListHasNoPersonalData() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(reviewRepository.search(any(), any())).thenReturn(Flux.just(TestData.review(USER_A, product, 5)));
        when(reviewRepository.count(any())).thenReturn(Mono.just(1L));

        StepVerifier.create(service.listPublic(PRODUCT_ID, null, PageQuery.of(0, 20)))
                .assertNext(page -> assertThat(page.content()).singleElement().satisfies(review -> {
                    assertThat(review.rating()).isEqualTo(5);
                    assertThat(review.userId()).isNull();
                    assertThat(review.status()).isNull();
                }))
                .verifyComplete();
    }

    @Test
    void missingOwnReviewIsNotFound() {
        String id = Review.idOf(USER_A, PRODUCT_ID);
        when(reviewRepository.findById(id)).thenReturn(Mono.empty());
        when(reviewRepository.update(eq(id), any())).thenReturn(Mono.empty());
        when(reviewRepository.delete(eq(id), any())).thenReturn(Mono.empty());

        StepVerifier.create(service.getOwn(TestData.customer(USER_A), PRODUCT_ID))
                .expectError(ReviewNotFoundException.class).verify();
        StepVerifier.create(service.updateOwn(TestData.customer(USER_A), PRODUCT_ID, REQUEST))
                .expectError(ReviewNotFoundException.class).verify();
        StepVerifier.create(service.deleteOwn(TestData.customer(USER_A), PRODUCT_ID))
                .expectError(ReviewNotFoundException.class).verify();
    }
}
