package com.shopmcp.product.service;

import com.shopmcp.product.dto.request.UpdateProductStatusRequest;
import com.shopmcp.product.dto.response.ManagedProductResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ProductModerationService {

    private static final Logger log = LoggerFactory.getLogger(ProductModerationService.class);

    private final ProductRepository productRepository;
    private final CategoryService categoryService;
    private final TimeSource timeSource;

    public ProductModerationService(ProductRepository productRepository, CategoryService categoryService,
                                    TimeSource timeSource) {
        this.productRepository = productRepository;
        this.categoryService = categoryService;
        this.timeSource = timeSource;
    }

    public Mono<ManagedProductResponse> changeStatus(CurrentUser moderator, String productId,
                                                     UpdateProductStatusRequest request) {
        return productRepository.findById(productId)
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                .flatMap(existing -> isUnchanged(existing, request.status())
                        ? Mono.just(existing)
                        : productRepository.update(productId,
                                        current -> current.withModeratedStatus(request.status(), timeSource.now()))
                                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                                .doOnNext(updated -> logStatusChange(existing.status(), updated, moderator,
                                        request.reason())))
                .flatMap(product -> categoryService.findById(product.categoryId())
                        .map(category -> ProductMapper.toManaged(product, category, null))
                        .defaultIfEmpty(ProductMapper.toManaged(product, null, null)));
    }

    private static boolean isUnchanged(Product product, ProductStatus requested) {
        return product.status() == requested
                && product.deactivatedByAdmin() == (requested == ProductStatus.INACTIVE);
    }

    private static void logStatusChange(ProductStatus from, Product updated, CurrentUser moderator, String reason) {
        log.atInfo().setMessage("Product status moderated")
                .addKeyValue("productId", updated.id())
                .addKeyValue("vendorId", updated.vendorId())
                .addKeyValue("from", from)
                .addKeyValue("to", updated.status())
                .addKeyValue("moderatorUserId", moderator.userId())
                .addKeyValue("reason", reason)
                .log();
    }
}
