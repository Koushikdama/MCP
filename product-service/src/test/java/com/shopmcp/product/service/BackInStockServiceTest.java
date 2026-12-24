package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static com.shopmcp.product.support.TestData.WISHLIST;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.NotificationClient;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.WishlistRepository;
import com.shopmcp.product.support.TestData;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class BackInStockServiceTest {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private WishlistRepository wishlistRepository;

    @Mock
    private NotificationClient notificationClient;

    private final Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
    private BackInStockService service;

    @BeforeEach
    void setUp() {
        service = new BackInStockService(productRepository, wishlistRepository, notificationClient,
                new ProductProperties(Duration.ofSeconds(60), 5, new ProductProperties.Images(8, 1), WISHLIST),
                new TimeSource(Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    @Test
    void notifiesEveryPageAndSkipsRecentlyNotifiedCustomers() {
        WishlistItem first = item("a", null);
        WishlistItem recent = item("b", NOW.minus(Duration.ofHours(23)));
        WishlistItem older = item("c", NOW.minus(Duration.ofHours(24)));
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(wishlistRepository.findByProduct(PRODUCT_ID, null, 2)).thenReturn(Flux.just(first, recent));
        when(wishlistRepository.findByProduct(PRODUCT_ID, "b", 2)).thenReturn(Flux.just(older));
        when(wishlistRepository.claimNotification(any(), any(), any())).thenReturn(Mono.just(true));
        when(notificationClient.send(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.notifyInterested(PRODUCT_ID)).expectNext(2L).verifyComplete();

        verify(notificationClient, times(2)).send(argThat(request -> "BACK_IN_STOCK".equals(request.type())
                && "USER".equals(request.recipientType()) && request.channels().contains("EMAIL")));
        verify(wishlistRepository, never()).claimNotification(eq("b"), any(), any());
    }

    @Test
    void failedNotificationIsReleasedAndDoesNotStopTheOthers() {
        WishlistItem first = item("a", null);
        WishlistItem second = item("b", null);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(wishlistRepository.findByProduct(PRODUCT_ID, null, 2)).thenReturn(Flux.just(first, second));
        when(wishlistRepository.findByProduct(PRODUCT_ID, "b", 2)).thenReturn(Flux.empty());
        when(wishlistRepository.claimNotification(any(), any(), any())).thenReturn(Mono.just(true));
        when(wishlistRepository.releaseNotification(first, NOW)).thenReturn(Mono.empty());
        when(notificationClient.send(argThat(request -> request != null && "user-a".equals(request.recipientId()))))
                .thenReturn(Mono.error(new IllegalStateException()));
        when(notificationClient.send(argThat(request -> request != null && "user-b".equals(request.recipientId()))))
                .thenReturn(Mono.empty());

        StepVerifier.create(service.notifyInterested(PRODUCT_ID)).expectNext(1L).verifyComplete();
        verify(wishlistRepository).releaseNotification(first, NOW);
    }

    @Test
    void hiddenProductNotifiesNobody() {
        when(productRepository.findById(PRODUCT_ID))
                .thenReturn(Mono.just(product.withStatus(ProductStatus.INACTIVE, NOW)));

        StepVerifier.create(service.notifyInterested(PRODUCT_ID)).verifyComplete();
        verify(notificationClient, never()).send(any());
    }

    private static WishlistItem item(String id, Instant lastNotifiedAt) {
        return new WishlistItem(id, "user-" + id, PRODUCT_ID, "Earbuds", NOW, lastNotifiedAt);
    }
}
