package com.shopmcp.product.service;

import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ProductSummaryResponse;
import com.shopmcp.product.dto.response.WishlistItemResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.WishlistRepository;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.web.PageQuery;
import java.util.List;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class WishlistService {

    private final WishlistRepository wishlistRepository;
    private final ProductRepository productRepository;
    private final ProductQueryService productQueryService;
    private final ProductProperties.Wishlist properties;
    private final TimeSource timeSource;

    public WishlistService(WishlistRepository wishlistRepository, ProductRepository productRepository,
                           ProductQueryService productQueryService, ProductProperties properties,
                           TimeSource timeSource) {
        this.wishlistRepository = wishlistRepository;
        this.productRepository = productRepository;
        this.productQueryService = productQueryService;
        this.properties = properties.wishlist();
        this.timeSource = timeSource;
    }

    public Mono<PageResponse<WishlistItemResponse>> list(CurrentUser user, PageQuery page) {
        return Mono.zip(wishlistRepository.findByUser(user.userId(), page).collectList(),
                        wishlistRepository.countByUser(user.userId()))
                .flatMap(result -> describe(result.getT1())
                        .map(content -> PageResponse.of(content, page, result.getT2())));
    }

    public Mono<WishlistEntry> add(CurrentUser user, String productId) {
        return productRepository.findById(productId)
                .filter(Product::isPubliclyVisible)
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                .flatMap(product -> add(WishlistItem.of(user.userId(), product, timeSource.now()), product));
    }

    public Mono<Void> remove(CurrentUser user, String productId) {
        return wishlistRepository.delete(WishlistItem.idOf(user.userId(), productId));
    }

    private Mono<WishlistEntry> add(WishlistItem item, Product product) {
        return wishlistRepository.add(item, properties.maxItems())
                .flatMap(created -> stored(item, created)
                        .zipWith(productQueryService.publicSummaries(List.of(product)))
                        .map(parts -> new WishlistEntry(toResponse(parts.getT1(), parts.getT2().get(product.id())),
                                created)));
    }

    private Mono<WishlistItem> stored(WishlistItem item, boolean created) {
        return created ? Mono.just(item) : wishlistRepository.findById(item.id()).defaultIfEmpty(item);
    }

    private Mono<List<WishlistItemResponse>> describe(List<WishlistItem> items) {
        return productRepository.findAllById(items.stream().map(WishlistItem::productId).toList())
                .filter(Product::isPubliclyVisible)
                .collectList()
                .flatMap(productQueryService::publicSummaries)
                .map(products -> items.stream()
                        .map(item -> toResponse(item, products.get(item.productId())))
                        .toList());
    }

    private static WishlistItemResponse toResponse(WishlistItem item, ProductSummaryResponse product) {
        return product == null
                ? new WishlistItemResponse(item.productId(), item.productName(), false, false, item.addedAt(), null)
                : new WishlistItemResponse(item.productId(), product.name(), true, product.inStock(),
                        item.addedAt(), product);
    }
}
