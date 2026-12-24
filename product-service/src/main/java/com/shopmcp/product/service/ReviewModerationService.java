package com.shopmcp.product.service;

import com.shopmcp.product.dto.request.ReviewSearchCriteria;
import com.shopmcp.product.dto.request.UpdateReviewStatusRequest;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ReviewResponse;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.exception.ReviewNotFoundException;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.mapper.ReviewMapper;
import com.shopmcp.product.repository.ReviewFilter;
import com.shopmcp.product.repository.ReviewRepository;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.security.Permission;
import com.shopmcp.product.web.PageQuery;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ReviewModerationService {

    private static final String VENDOR_ID = "vendorId";
    private static final String REASON = "reason";
    private static final String REASON_REQUIRED = "must not be blank when status is HIDDEN";
    private static final String MODERATION_REQUIRED = "filter requires the " + Permission.REVIEWS_MODERATE.value()
            + " permission";
    private static final Logger log = LoggerFactory.getLogger(ReviewModerationService.class);

    private final ReviewRepository reviewRepository;
    private final VendorContextService vendorContextService;
    private final ReviewEvents reviewEvents;
    private final TimeSource timeSource;

    public ReviewModerationService(ReviewRepository reviewRepository, VendorContextService vendorContextService,
                                   ReviewEvents reviewEvents, TimeSource timeSource) {
        this.reviewRepository = reviewRepository;
        this.vendorContextService = vendorContextService;
        this.reviewEvents = reviewEvents;
        this.timeSource = timeSource;
    }

    public Mono<PageResponse<ReviewResponse>> list(CurrentUser caller, ReviewSearchCriteria criteria) {
        return Mono.defer(() -> {
            PageQuery page = PageQuery.of(criteria.page(), criteria.size());
            ReviewFilter filter = new ReviewFilter(criteria.productId(), criteria.vendorId(), criteria.status(),
                    criteria.rating());
            if (caller.hasPermission(Permission.REVIEWS_MODERATE)) {
                return search(filter, page, ReviewMapper::toFull);
            }
            if (criteria.vendorId() != null) {
                throw new ValidationException(VENDOR_ID, MODERATION_REQUIRED, criteria.vendorId());
            }
            return vendorContextService.requireApprovedVendor(caller)
                    .flatMap(vendor -> search(filter.ofVendor(vendor.id()), page, ReviewMapper::toManaged));
        });
    }

    public Mono<ReviewResponse> changeStatus(CurrentUser moderator, String reviewId,
                                             UpdateReviewStatusRequest request) {
        return Mono.defer(() -> {
            String reason = Texts.trimToNull(request.reason());
            if (request.status() == ReviewStatus.HIDDEN && reason == null) {
                throw new ValidationException(REASON, REASON_REQUIRED, request.reason());
            }
            return reviewRepository.update(reviewId,
                            current -> current.withStatus(request.status(), reason, timeSource.now()))
                    .switchIfEmpty(Mono.error(ReviewNotFoundException::new))
                    .doOnNext(review -> logStatusChange(review, moderator, reason))
                    .flatMap(review -> reviewEvents.ratingChanged(review).thenReturn(review))
                    .map(ReviewMapper::toFull);
        });
    }

    private Mono<PageResponse<ReviewResponse>> search(ReviewFilter filter, PageQuery page,
                                                      Function<Review, ReviewResponse> view) {
        return Mono.zip(reviewRepository.search(filter, page).map(view).collectList(), reviewRepository.count(filter))
                .map(result -> PageResponse.of(result.getT1(), page, result.getT2()));
    }

    private static void logStatusChange(Review review, CurrentUser moderator, String reason) {
        log.atInfo().setMessage("Review status moderated")
                .addKeyValue("reviewId", review.id())
                .addKeyValue("productId", review.productId())
                .addKeyValue("to", review.status())
                .addKeyValue("moderatorUserId", moderator.userId())
                .addKeyValue("reason", reason)
                .log();
    }
}
