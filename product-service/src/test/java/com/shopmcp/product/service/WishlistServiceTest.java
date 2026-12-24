package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static com.shopmcp.product.support.TestData.WISHLIST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.WishlistFullException;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.WishlistRepository;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.web.PageQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class WishlistServiceTest {

    @Mock
    private WishlistRepository wishlistRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductQueryService productQueryService;

    private final Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
    private WishlistService service;

    @BeforeEach
    void setUp() {
        service = new WishlistService(wishlistRepository, productRepository, productQueryService,
                new ProductProperties(Duration.ofSeconds(60), 5, new ProductProperties.Images(8, 1), WISHLIST),
                new TimeSource(Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    @Test
    void hiddenProductCannotBeSaved() {
        when(productRepository.findById(PRODUCT_ID))
                .thenReturn(Mono.just(product.withStatus(ProductStatus.INACTIVE, NOW)));

        StepVerifier.create(service.add(TestData.customer(USER_A), PRODUCT_ID))
                .expectError(ProductNotFoundException.class)
                .verify();
        verify(wishlistRepository, never()).add(any(), eq(WISHLIST.maxItems()));
    }

    @Test
    void fullWishlistIsReported() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(wishlistRepository.add(any(), eq(WISHLIST.maxItems())))
                .thenReturn(Mono.error(new WishlistFullException(WISHLIST.maxItems())));

        StepVerifier.create(service.add(TestData.customer(USER_A), PRODUCT_ID))
                .expectError(WishlistFullException.class)
                .verify();
    }

    @Test
    void hiddenProductIsListedByNameOnly() {
        PageQuery page = PageQuery.of(0, 20);
        when(wishlistRepository.findByUser(USER_A, page)).thenReturn(Flux.just(WishlistItem.of(USER_A, product, NOW)));
        when(wishlistRepository.countByUser(USER_A)).thenReturn(Mono.just(1L));
        when(productRepository.findAllById(List.of(PRODUCT_ID)))
                .thenReturn(Flux.just(product.withStatus(ProductStatus.INACTIVE, NOW)));
        when(productQueryService.publicSummaries(List.of())).thenReturn(Mono.just(Map.of()));

        StepVerifier.create(service.list(TestData.customer(USER_A), page))
                .assertNext(result -> assertThat(result.content()).singleElement().satisfies(item -> {
                    assertThat(item.productName()).isEqualTo(product.name());
                    assertThat(item.available()).isFalse();
                    assertThat(item.product()).isNull();
                }))
                .verifyComplete();
    }
}
