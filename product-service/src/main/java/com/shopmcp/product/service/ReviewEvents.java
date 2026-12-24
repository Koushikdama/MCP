package com.shopmcp.product.service;

import com.shopmcp.product.client.NotificationClient;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.NotificationRequestDto;
import com.shopmcp.product.client.dto.VendorRatingDto;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.repository.ReviewRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ReviewEvents {

    static final String NOTIFICATION_TYPE = "REVIEW_RECEIVED";
    private static final String VENDOR = "VENDOR";
    private static final String TITLE = "New review";
    private static final String REFERENCE_TYPE = "PRODUCT";
    private static final List<String> CHANNELS = List.of("IN_APP");
    private static final Logger log = LoggerFactory.getLogger(ReviewEvents.class);

    private final ReviewRepository reviewRepository;
    private final VendorClient vendorClient;
    private final NotificationClient notificationClient;

    public ReviewEvents(ReviewRepository reviewRepository, VendorClient vendorClient,
                        NotificationClient notificationClient) {
        this.reviewRepository = reviewRepository;
        this.vendorClient = vendorClient;
        this.notificationClient = notificationClient;
    }

    public Mono<Void> created(Review review) {
        return detached(review, refreshVendorRating(review).then(notifyVendor(review)));
    }

    public Mono<Void> ratingChanged(Review review) {
        return detached(review, refreshVendorRating(review));
    }

    private Mono<Void> refreshVendorRating(Review review) {
        return reviewRepository.visibleRatingOfVendor(review.vendorId())
                .flatMap(rating -> vendorClient.updateRating(review.vendorId(),
                        new VendorRatingDto(rating.average(), rating.count())))
                .onErrorResume(error -> warn("Vendor rating refresh failed", review, error));
    }

    private Mono<Void> notifyVendor(Review review) {
        String message = review.authorName() + " rated " + review.productName() + " " + review.rating()
                + " out of 5.";
        return notificationClient.send(new NotificationRequestDto(VENDOR, review.vendorId(), NOTIFICATION_TYPE, TITLE,
                        message, CHANNELS, REFERENCE_TYPE, review.productId()))
                .onErrorResume(error -> warn("Review notification failed", review, error));
    }

    private static Mono<Void> detached(Review review, Mono<Void> work) {
        return Mono.deferContextual(context -> {
            work.onErrorResume(error -> warn("Review follow-up failed", review, error))
                    .contextWrite(context)
                    .subscribe();
            return Mono.empty();
        });
    }

    private static Mono<Void> warn(String message, Review review, Throwable error) {
        log.atWarn().setMessage(message)
                .addKeyValue("reviewId", review.id())
                .addKeyValue("vendorId", review.vendorId())
                .setCause(error)
                .log();
        return Mono.empty();
    }
}
