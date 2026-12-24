package com.shopmcp.product.controller;

import com.shopmcp.product.config.OpenApiConfig;
import com.shopmcp.product.dto.request.ReviewRequest;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ReviewResponse;
import com.shopmcp.product.security.CurrentUserResolver;
import com.shopmcp.product.service.ReviewService;
import com.shopmcp.product.validation.ProductConstraints;
import com.shopmcp.product.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/products/{productId}/reviews")
@Tag(name = "reviews")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class ReviewController {

    private static final String PRODUCT_ID = "productId";
    private static final String OWN_REVIEW_LOCATION = "/api/products/%s/reviews/me";

    private final ReviewService reviewService;
    private final CurrentUserResolver currentUserResolver;

    public ReviewController(ReviewService reviewService, CurrentUserResolver currentUserResolver) {
        this.reviewService = reviewService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "List product reviews", description = "Visible reviews, newest first.")
    public Mono<PageResponse<ReviewResponse>> list(
            @PathVariable String productId,
            @RequestParam(required = false) @Min(ProductConstraints.RATING_MIN) @Max(ProductConstraints.RATING_MAX)
            Integer rating,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        PageQuery pageQuery = PageQuery.of(page, size);
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> reviewService.listPublic(id, rating, pageQuery));
    }

    @PostMapping
    @Operation(summary = "Review a product",
            description = "One review per customer, only after the product was delivered to them.")
    public Mono<ResponseEntity<ReviewResponse>> create(@PathVariable String productId,
                                                       @Valid @RequestBody ReviewRequest request) {
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> currentUserResolver.currentUser()
                        .flatMap(user -> reviewService.create(user, id, request)))
                .map(review -> ResponseEntity.created(URI.create(OWN_REVIEW_LOCATION.formatted(review.productId())))
                        .body(review));
    }

    @GetMapping("/me")
    @Operation(summary = "Get my review")
    public Mono<ReviewResponse> getOwn(@PathVariable String productId) {
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> currentUserResolver.currentUser().flatMap(user -> reviewService.getOwn(user, id)));
    }

    @PutMapping("/me")
    @Operation(summary = "Edit my review", description = "A review hidden by an admin stays hidden.")
    public Mono<ReviewResponse> updateOwn(@PathVariable String productId,
                                          @Valid @RequestBody ReviewRequest request) {
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> currentUserResolver.currentUser()
                        .flatMap(user -> reviewService.updateOwn(user, id, request)));
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete my review", description = "A review hidden by an admin cannot be deleted.")
    public Mono<Void> deleteOwn(@PathVariable String productId) {
        return PathIds.uuid(PRODUCT_ID, productId)
                .flatMap(id -> currentUserResolver.currentUser().flatMap(user -> reviewService.deleteOwn(user, id)));
    }
}
