package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.NotificationClient;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.VendorRatingDto;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.repository.ReviewRepository;
import com.shopmcp.product.support.TestData;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ReviewEventsTest {

    @Mock
    private ReviewRepository reviewRepository;

    @Mock
    private VendorClient vendorClient;

    @Mock
    private NotificationClient notificationClient;

    private final Review review = TestData.review(USER_A, TestData.product(PRODUCT_ID, VENDOR_A, AUDIO), 5);

    @Test
    void newReviewSendsTheAbsoluteRatingAndNotifiesTheVendor() {
        when(reviewRepository.visibleRatingOfVendor(VENDOR_A)).thenReturn(Mono.just(new ProductRating(14, 3)));
        when(vendorClient.updateRating(VENDOR_A, new VendorRatingDto(new BigDecimal("4.7"), 3)))
                .thenReturn(Mono.empty());
        when(notificationClient.send(any())).thenReturn(Mono.empty());

        StepVerifier.create(events().created(review)).verifyComplete();

        verify(vendorClient).updateRating(VENDOR_A, new VendorRatingDto(new BigDecimal("4.7"), 3));
        verify(notificationClient).send(argThat(request -> "REVIEW_RECEIVED".equals(request.type())
                && "VENDOR".equals(request.recipientType()) && VENDOR_A.equals(request.recipientId())));
    }

    @Test
    void failuresNeverReachTheCaller() {
        when(reviewRepository.visibleRatingOfVendor(VENDOR_A)).thenReturn(Mono.error(new IllegalStateException()));
        when(notificationClient.send(any())).thenReturn(Mono.error(new IllegalStateException()));

        StepVerifier.create(events().created(review)).verifyComplete();

        verify(notificationClient).send(any());
    }

    private ReviewEvents events() {
        return new ReviewEvents(reviewRepository, vendorClient, notificationClient);
    }
}
