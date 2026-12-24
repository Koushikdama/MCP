package com.shopmcp.product.service;

import com.shopmcp.product.client.NotificationClient;
import com.shopmcp.product.client.dto.NotificationRequestDto;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.WishlistRepository;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class BackInStockService {

    static final String NOTIFICATION_TYPE = "BACK_IN_STOCK";
    private static final String USER = "USER";
    private static final String TITLE = "Back in stock";
    private static final String REFERENCE_TYPE = "PRODUCT";
    private static final List<String> CHANNELS = List.of("IN_APP", "EMAIL");
    private static final Logger log = LoggerFactory.getLogger(BackInStockService.class);

    private final ProductRepository productRepository;
    private final WishlistRepository wishlistRepository;
    private final NotificationClient notificationClient;
    private final ProductProperties.Wishlist properties;
    private final TimeSource timeSource;

    public BackInStockService(ProductRepository productRepository, WishlistRepository wishlistRepository,
                              NotificationClient notificationClient, ProductProperties properties,
                              TimeSource timeSource) {
        this.productRepository = productRepository;
        this.wishlistRepository = wishlistRepository;
        this.notificationClient = notificationClient;
        this.properties = properties.wishlist();
        this.timeSource = timeSource;
    }

    public Mono<Void> announce(String productId) {
        return Mono.deferContextual(context -> {
            notifyInterested(productId)
                    .onErrorResume(error -> {
                        log.atError().setMessage("Back in stock run failed")
                                .addKeyValue("productId", productId)
                                .setCause(error)
                                .log();
                        return Mono.empty();
                    })
                    .contextWrite(context)
                    .subscribe();
            return Mono.empty();
        });
    }

    Mono<Long> notifyInterested(String productId) {
        return productRepository.findById(productId)
                .filter(Product::isPubliclyVisible)
                .flatMap(product -> interested(productId)
                        .flatMap(item -> notifyOnce(item, product), properties.notifyConcurrency())
                        .filter(Boolean::booleanValue)
                        .count())
                .doOnNext(sent -> log.atInfo().setMessage("Back in stock notifications sent")
                        .addKeyValue("productId", productId)
                        .addKeyValue("sent", sent)
                        .log());
    }

    private Flux<WishlistItem> interested(String productId) {
        return page(productId, null)
                .expand(items -> items.size() < properties.notifyPageSize()
                        ? Mono.empty()
                        : page(productId, items.getLast().id()))
                .concatMapIterable(Function.identity(), 1);
    }

    private Mono<List<WishlistItem>> page(String productId, String afterItemId) {
        return wishlistRepository.findByProduct(productId, afterItemId, properties.notifyPageSize()).collectList();
    }

    private Mono<Boolean> notifyOnce(WishlistItem item, Product product) {
        Instant now = timeSource.now();
        Instant notifiedBefore = now.minus(properties.renotifyAfter());
        if (!item.isNotifiable(notifiedBefore)) {
            return Mono.just(false);
        }
        return wishlistRepository.claimNotification(item.id(), notifiedBefore, now)
                .filter(Boolean::booleanValue)
                .flatMap(claimed -> notificationClient.send(toNotification(item, product))
                        .thenReturn(true)
                        .onErrorResume(error -> wishlistRepository.releaseNotification(item, now)
                                .then(Mono.error(error))))
                .defaultIfEmpty(false)
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Back in stock notification failed")
                            .addKeyValue("productId", product.id())
                            .addKeyValue("userId", item.userId())
                            .setCause(error)
                            .log();
                    return Mono.just(false);
                });
    }

    private static NotificationRequestDto toNotification(WishlistItem item, Product product) {
        return new NotificationRequestDto(USER, item.userId(), NOTIFICATION_TYPE, TITLE,
                product.name() + " from your wishlist is available again.", CHANNELS, REFERENCE_TYPE, product.id());
    }
}
