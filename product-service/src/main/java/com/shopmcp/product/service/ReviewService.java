package com.shopmcp.product.service;

import com.shopmcp.product.client.OrderClient;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.DeliveryDto;
import com.shopmcp.product.dto.request.ReviewRequest;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ReviewResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ReviewHiddenException;
import com.shopmcp.product.exception.ReviewNotAllowedException;
import com.shopmcp.product.exception.ReviewNotFoundException;
import com.shopmcp.product.mapper.ReviewMapper;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.ReviewFilter;
import com.shopmcp.product.repository.ReviewRepository;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.web.PageQuery;
import java.time.Instant;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ReviewService {

    private static final String DEFAULT_AUTHOR = "Customer";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final ReviewRepository reviewRepository;
    private final ProductRepository productRepository;
    private final OrderClient orderClient;
    private final VendorClient vendorClient;
    private final ReviewEvents reviewEvents;
    private final TimeSource timeSource;

    public ReviewService(ReviewRepository reviewRepository, ProductRepository productRepository,
                         OrderClient orderClient, VendorClient vendorClient, ReviewEvents reviewEvents,
                         TimeSource timeSource) {
        this.reviewRepository = reviewRepository;
        this.productRepository = productRepository;
        this.orderClient = orderClient;
        this.vendorClient = vendorClient;
        this.reviewEvents = reviewEvents;
        this.timeSource = timeSource;
    }

    public Mono<PageResponse<ReviewResponse>> listPublic(String productId, Integer rating, PageQuery page) {
        ReviewFilter filter = ReviewFilter.visibleOf(productId, rating);
        return visibleProduct(productId)
                .flatMap(product -> Mono.zip(
                        reviewRepository.search(filter, page).map(ReviewMapper::toPublic).collectList(),
                        reviewRepository.count(filter)))
                .map(result -> PageResponse.of(result.getT1(), page, result.getT2()));
    }

    public Mono<ReviewResponse> create(CurrentUser user, String productId, ReviewRequest request) {
        return visibleProduct(productId)
                .flatMap(product -> requireNotOwnStore(user, product)
                        .then(requireDelivered(user, productId))
                        .then(Mono.defer(() -> reviewRepository.create(newReview(user, product, request)))))
                .flatMap(review -> reviewEvents.created(review).thenReturn(review))
                .map(ReviewMapper::toManaged);
    }

    public Mono<ReviewResponse> getOwn(CurrentUser user, String productId) {
        return reviewRepository.findById(Review.idOf(user.userId(), productId))
                .switchIfEmpty(Mono.error(ReviewNotFoundException::new))
                .map(ReviewMapper::toManaged);
    }

    public Mono<ReviewResponse> updateOwn(CurrentUser user, String productId, ReviewRequest request) {
        return reviewRepository.update(Review.idOf(user.userId(), productId),
                        current -> current.withContent(request.rating(), Texts.trimToNull(request.title()),
                                Texts.trimToNull(request.comment()), timeSource.now()))
                .switchIfEmpty(Mono.error(ReviewNotFoundException::new))
                .flatMap(review -> reviewEvents.ratingChanged(review).thenReturn(review))
                .map(ReviewMapper::toManaged);
    }

    public Mono<Void> deleteOwn(CurrentUser user, String productId) {
        return reviewRepository.delete(Review.idOf(user.userId(), productId), ReviewService::requireDeletable)
                .switchIfEmpty(Mono.error(ReviewNotFoundException::new))
                .flatMap(reviewEvents::ratingChanged);
    }

    private Mono<Product> visibleProduct(String productId) {
        return productRepository.findById(productId)
                .filter(Product::isPubliclyVisible)
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)));
    }

    private Mono<Void> requireNotOwnStore(CurrentUser user, Product product) {
        if (!user.permissions().contains(StorePermission.STORE_MANAGE)) {
            return Mono.empty();
        }
        return vendorClient.findByUserId(user.userId())
                .filter(vendor -> product.isOwnedBy(vendor.id()))
                .flatMap(vendor -> Mono.error(ReviewNotAllowedException.ownProduct()));
    }

    private Mono<Void> requireDelivered(CurrentUser user, String productId) {
        return Mono.defer(() -> orderClient.findDelivery(user.userId(), productId))
                .filter(DeliveryDto::delivered)
                .switchIfEmpty(Mono.error(ReviewNotAllowedException::notDelivered))
                .then();
    }

    private Review newReview(CurrentUser user, Product product, ReviewRequest request) {
        Instant now = timeSource.now();
        return new Review(Review.idOf(user.userId(), product.id()), product.id(), product.vendorId(), product.name(),
                user.userId(), firstName(user.name()), request.rating(), Texts.trimToNull(request.title()),
                Texts.trimToNull(request.comment()), ReviewStatus.VISIBLE, null, now, now);
    }

    private static void requireDeletable(Review review) {
        if (review.isHidden()) {
            throw new ReviewHiddenException();
        }
    }

    private static String firstName(String name) {
        String trimmed = Texts.trimToNull(name);
        return trimmed == null || trimmed.contains("@") ? DEFAULT_AUTHOR : WHITESPACE.split(trimmed)[0];
    }
}
