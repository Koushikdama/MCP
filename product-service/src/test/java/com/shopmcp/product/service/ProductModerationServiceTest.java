package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.dto.request.UpdateProductStatusRequest;
import com.shopmcp.product.dto.response.ManagedProductResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.support.TestData;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ProductModerationServiceTest {

    @Mock
    private ProductRepository productRepository;
    @Mock
    private CategoryService categoryService;
    @Mock
    private TimeSource timeSource;

    private ProductModerationService service;

    @BeforeEach
    void setUp() {
        service = new ProductModerationService(productRepository, categoryService, timeSource);
    }

    @Test
    void moderatorDeactivatesAnyVendorsProduct() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(timeSource.now()).thenReturn(TestData.NOW);
        when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.just(mutation.apply(product));
        });
        when(categoryService.findById(AUDIO)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(TestData.moderator(), PRODUCT_ID,
                        new UpdateProductStatusRequest(ProductStatus.INACTIVE, "Counterfeit")))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo("INACTIVE");
                    assertThat(response.deactivatedByAdmin()).isTrue();
                    assertThat(response.vendorId()).isEqualTo(VENDOR_A);
                    assertThat(response.version()).isEqualTo(1);
                })
                .verifyComplete();
    }

    @Test
    void moderatorDeactivationAlsoLocksProductTheOwnerTurnedOff() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);

        StepVerifier.create(moderate(product, ProductStatus.INACTIVE))
                .assertNext(response -> assertThat(response.deactivatedByAdmin()).isTrue())
                .verifyComplete();
    }

    @Test
    void moderatorActivationRemovesTheLock() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withModeratedStatus(ProductStatus.INACTIVE,
                TestData.NOW);

        StepVerifier.create(moderate(product, ProductStatus.ACTIVE))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo("ACTIVE");
                    assertThat(response.deactivatedByAdmin()).isFalse();
                })
                .verifyComplete();
    }

    private Mono<ManagedProductResponse> moderate(Product product, ProductStatus status) {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(timeSource.now()).thenReturn(TestData.NOW);
        when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.just(mutation.apply(product));
        });
        when(categoryService.findById(AUDIO)).thenReturn(Mono.empty());
        return service.changeStatus(TestData.moderator(), PRODUCT_ID, new UpdateProductStatusRequest(status, null));
    }

    @Test
    void unchangedStatusSkipsWrite() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(TestData.product(PRODUCT_ID, VENDOR_A,
                AUDIO)));
        when(categoryService.findById(AUDIO)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(TestData.moderator(), PRODUCT_ID,
                        new UpdateProductStatusRequest(ProductStatus.ACTIVE, null)))
                .assertNext(response -> assertThat(response.version()).isZero())
                .verifyComplete();
        verify(productRepository, never()).update(any(), any());
    }

    @Test
    void unknownProductIsNotFound() {
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(TestData.moderator(), PRODUCT_ID,
                        new UpdateProductStatusRequest(ProductStatus.INACTIVE, null)))
                .expectError(ProductNotFoundException.class)
                .verify();
    }
}
