package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.ELECTRONICS;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.USER_B;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static com.shopmcp.product.support.TestData.VENDOR_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.InventoryClient;
import com.shopmcp.product.client.dto.CreateInventoryRequestDto;
import com.shopmcp.product.client.dto.InventoryDto;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.dto.request.CreateProductRequest;
import com.shopmcp.product.dto.request.ProductAttributeRequest;
import com.shopmcp.product.dto.request.UpdateProductRequest;
import com.shopmcp.product.dto.request.UpdateProductStatusRequest;
import com.shopmcp.product.dto.response.ManagedProductResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.CategoryNotLeafException;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import com.shopmcp.product.exception.ErrorCode;
import com.shopmcp.product.exception.ProductDeactivatedByAdminException;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ShopException;
import com.shopmcp.product.exception.SkuAlreadyExistsException;
import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.UniqueConstraintViolationException;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.support.TestData;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ProductManagementServiceTest {

    private static final CurrentUser VENDOR_A_USER = TestData.vendorUser(USER_A);
    private static final CurrentUser VENDOR_B_USER = TestData.vendorUser(USER_B);
    private static final UpdateProductStatusRequest INACTIVE =
            new UpdateProductStatusRequest(ProductStatus.INACTIVE, "Out of season");

    @Mock
    private VendorContextService vendorContextService;
    @Mock
    private ProductModerationService productModerationService;
    @Mock
    private CategoryService categoryService;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private InventoryClient inventoryClient;
    @Mock
    private TimeSource timeSource;

    private ProductManagementService service;

    @BeforeEach
    void setUp() {
        ProductProperties properties = new ProductProperties(Duration.ofSeconds(60), 5,
                new ProductProperties.Images(8, 2_097_152), TestData.WISHLIST);
        service = new ProductManagementService(vendorContextService, productModerationService, categoryService,
                productRepository, inventoryClient, new SlugGenerator(), timeSource, properties);
        lenient().when(timeSource.now()).thenReturn(NOW);
        lenient().when(vendorContextService.requireApprovedVendor(VENDOR_A_USER))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));
        lenient().when(vendorContextService.requireApprovedVendor(VENDOR_B_USER))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_B, USER_B, "APPROVED")));
    }

    @Test
    void createNormalizesSkuDefaultsAndCreatesInventory() {
        when(categoryService.requireActiveLeaf(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS,
                "Audio", "audio")));
        when(productRepository.existsByVendorIdAndSku(VENDOR_A, "ACME-EB-141")).thenReturn(Mono.just(false));
        when(productRepository.create(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(inventoryClient.createInventory(any())).thenAnswer(invocation -> Mono.just(
                InventoryDto.created(invocation.getArgument(0))));

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest(" acme-eb-141 ", null, null)))
                .assertNext(response -> {
                    assertThat(response.sku()).isEqualTo("ACME-EB-141");
                    assertThat(response.vendorId()).isEqualTo(VENDOR_A);
                    assertThat(response.mrp()).isEqualByComparingTo("1299.00");
                    assertThat(response.currency()).isEqualTo("INR");
                    assertThat(response.status()).isEqualTo("ACTIVE");
                    assertThat(response.slug()).startsWith("boat-airdopes-141-")
                            .endsWith(response.id().substring(0, 6));
                    assertThat(response.inventory().availableQuantity()).isEqualTo(50);
                    assertThat(response.inventory().lowStockThreshold()).isEqualTo(5);
                    assertThat(response.attributes()).extracting("name").containsExactly("Battery Life", "Color");
                })
                .verifyComplete();

        ArgumentCaptor<CreateInventoryRequestDto> inventory = ArgumentCaptor.forClass(CreateInventoryRequestDto.class);
        verify(inventoryClient).createInventory(inventory.capture());
        assertThat(inventory.getValue().vendorId()).isEqualTo(VENDOR_A);
        assertThat(inventory.getValue().initialQuantity()).isEqualTo(50);
    }

    @Test
    void createWithExistingSkuConflicts() {
        when(categoryService.requireActiveLeaf(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS,
                "Audio", "audio")));
        when(productRepository.existsByVendorIdAndSku(VENDOR_A, "ACME-EB-141")).thenReturn(Mono.just(true));

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest("acme-eb-141", null, null)))
                .expectError(SkuAlreadyExistsException.class)
                .verify();
        verify(productRepository, never()).create(any());
        verify(inventoryClient, never()).createInventory(any());
    }

    @Test
    void createSkuRaceMapsToConflict() {
        when(categoryService.requireActiveLeaf(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS,
                "Audio", "audio")));
        when(productRepository.existsByVendorIdAndSku(VENDOR_A, "ACME-EB-141")).thenReturn(Mono.just(false));
        when(productRepository.create(any())).thenReturn(Mono.error(new UniqueConstraintViolationException(
                ProductRepository.SKU_CONSTRAINT)));

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest("acme-eb-141", null, null)))
                .expectError(SkuAlreadyExistsException.class)
                .verify();
    }

    @Test
    void createInNonLeafCategoryFailsValidation() {
        when(categoryService.requireActiveLeaf(AUDIO)).thenReturn(Mono.error(new CategoryNotLeafException(AUDIO)));

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest("acme-eb-141", null, null)))
                .expectError(CategoryNotLeafException.class)
                .verify();
    }

    @Test
    void createByUnapprovedVendorIsForbidden() {
        when(vendorContextService.requireApprovedVendor(VENDOR_A_USER))
                .thenReturn(Mono.error(new VendorNotActiveException()));

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest("acme-eb-141", null, null)))
                .expectError(VendorNotActiveException.class)
                .verify();
    }

    @Test
    void inventoryFailureDeletesTheProduct() {
        when(categoryService.requireActiveLeaf(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS,
                "Audio", "audio")));
        when(productRepository.existsByVendorIdAndSku(VENDOR_A, "ACME-EB-141")).thenReturn(Mono.just(false));
        when(productRepository.create(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(inventoryClient.createInventory(any())).thenReturn(Mono.error(new DownstreamUnavailableException(
                InventoryClient.SERVICE, new IllegalStateException("down"))));
        when(productRepository.delete(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest("acme-eb-141", 7, new BigDecimal("1500"))))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        ArgumentCaptor<Product> deleted = ArgumentCaptor.forClass(Product.class);
        verify(productRepository).delete(deleted.capture());
        assertThat(deleted.getValue().sku()).isEqualTo("ACME-EB-141");
    }

    @Test
    void failedCompensationStillReturnsTheDownstreamError() {
        when(categoryService.requireActiveLeaf(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS,
                "Audio", "audio")));
        when(productRepository.existsByVendorIdAndSku(VENDOR_A, "ACME-EB-141")).thenReturn(Mono.just(false));
        when(productRepository.create(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(inventoryClient.createInventory(any())).thenReturn(Mono.error(new DownstreamUnavailableException(
                InventoryClient.SERVICE, new IllegalStateException("down"))));
        when(productRepository.delete(any())).thenReturn(Mono.error(new IllegalStateException("firestore down")));

        StepVerifier.create(service.create(VENDOR_A_USER, createRequest("acme-eb-141", null, null)))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void vendorBCannotUpdateVendorAProduct() {
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_B)).thenReturn(Mono.empty());

        StepVerifier.create(service.update(VENDOR_B_USER, PRODUCT_ID, updateRequest(AUDIO)))
                .expectError(ProductNotFoundException.class)
                .verify();
        verify(productRepository, never()).update(any(), any());
    }

    @Test
    void ownershipIsRecheckedInsideTheTransaction() {
        Product productOfA = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_B))
                .thenReturn(Mono.just(TestData.product(PRODUCT_ID, VENDOR_B, AUDIO)));
        when(categoryService.findById(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS, "Audio",
                "audio")));
        when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.fromCallable(() -> mutation.apply(productOfA));
        });

        StepVerifier.create(service.update(VENDOR_B_USER, PRODUCT_ID, updateRequest(AUDIO)))
                .expectError(ProductNotFoundException.class)
                .verify();
    }

    @Test
    void updateReplacesEditableFieldsAndBumpsVersion() {
        Product existing = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_A)).thenReturn(Mono.just(existing));
        when(categoryService.findById(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS, "Audio",
                "audio")));
        when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.fromCallable(() -> mutation.apply(existing));
        });

        StepVerifier.create(service.update(VENDOR_A_USER, PRODUCT_ID, updateRequest(AUDIO)))
                .assertNext(response -> {
                    assertThat(response.name()).isEqualTo("boAt Airdopes 141 ANC");
                    assertThat(response.slug()).isEqualTo(existing.slug());
                    assertThat(response.sku()).isEqualTo(existing.sku());
                    assertThat(response.version()).isEqualTo(1L);
                    assertThat(response.brand()).isNull();
                    assertThat(response.inventory()).isNull();
                    assertThat(response.attributes()).extracting("name").containsExactly("ANC");
                })
                .verifyComplete();
    }

    @Test
    void updateToNewCategoryRequiresActiveLeaf() {
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_A))
                .thenReturn(Mono.just(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO)));
        when(categoryService.requireActiveLeaf(ELECTRONICS))
                .thenReturn(Mono.error(new CategoryNotLeafException(ELECTRONICS)));

        StepVerifier.create(service.update(VENDOR_A_USER, PRODUCT_ID, updateRequest(ELECTRONICS)))
                .expectError(CategoryNotLeafException.class)
                .verify();
        verify(productRepository, never()).update(any(), any());
    }

    @Test
    void sameStatusIsANoOp() {
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_A))
                .thenReturn(Mono.just(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO)));
        when(categoryService.findById(AUDIO)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(VENDOR_A_USER, PRODUCT_ID,
                        new UpdateProductStatusRequest(ProductStatus.ACTIVE, null)))
                .assertNext(response -> assertThat(response.version()).isZero())
                .verifyComplete();
        verify(productRepository, never()).update(any(), any());
    }

    @Test
    void ownerDeactivatesOwnProduct() {
        Product existing = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_A)).thenReturn(Mono.just(existing));
        when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.fromCallable(() -> mutation.apply(existing));
        });
        when(categoryService.findById(AUDIO)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(VENDOR_A_USER, PRODUCT_ID, INACTIVE))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo("INACTIVE");
                    assertThat(response.version()).isEqualTo(1L);
                })
                .verifyComplete();
        verifyNoInteractions(productModerationService);
    }

    @Test
    void ownerCannotActivateProductAnAdminDeactivated() {
        Product existing = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withModeratedStatus(ProductStatus.INACTIVE,
                NOW);
        givenOwnerStatusUpdate(existing);

        StepVerifier.create(service.changeStatus(VENDOR_A_USER, PRODUCT_ID,
                        new UpdateProductStatusRequest(ProductStatus.ACTIVE, null)))
                .expectError(ProductDeactivatedByAdminException.class)
                .verify();
    }

    @Test
    void ownerActivatesProductTheyDeactivated() {
        Product existing = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE, NOW);
        givenOwnerStatusUpdate(existing);
        when(categoryService.findById(AUDIO)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(VENDOR_A_USER, PRODUCT_ID,
                        new UpdateProductStatusRequest(ProductStatus.ACTIVE, null)))
                .assertNext(response -> assertThat(response.status()).isEqualTo("ACTIVE"))
                .verifyComplete();
    }

    private void givenOwnerStatusUpdate(Product existing) {
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_A)).thenReturn(Mono.just(existing));
        when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.fromCallable(() -> mutation.apply(existing));
        });
    }

    @Test
    void storeManagerCannotChangeAnotherStoresProductStatus() {
        when(productRepository.findByIdAndVendorId(PRODUCT_ID, VENDOR_B)).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(VENDOR_B_USER, PRODUCT_ID, INACTIVE))
                .expectError(ProductNotFoundException.class)
                .verify();
        verify(productRepository, never()).update(any(), any());
        verifyNoInteractions(productModerationService);
    }

    @Test
    void moderatorStatusChangeUsesModerationRules() {
        CurrentUser moderator = TestData.moderator();
        ManagedProductResponse moderated = ProductMapper.toManaged(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO)
                .withStatus(ProductStatus.INACTIVE, NOW), null, null);
        when(productModerationService.changeStatus(moderator, PRODUCT_ID, INACTIVE)).thenReturn(Mono.just(moderated));

        StepVerifier.create(service.changeStatus(moderator, PRODUCT_ID, INACTIVE))
                .expectNext(moderated)
                .verifyComplete();
        verifyNoInteractions(vendorContextService, productRepository);
    }

    @Test
    void statusChangeWithoutModerationOrStorePermissionIsForbidden() {
        StepVerifier.create(service.changeStatus(TestData.customer(USER_B), PRODUCT_ID, INACTIVE))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOfSatisfying(ShopException.class,
                        shop -> assertThat(shop.getCode()).isEqualTo(ErrorCode.FORBIDDEN.name())))
                .verify();
        verifyNoInteractions(vendorContextService, productRepository, productModerationService);
    }

    @Test
    void entityRejectsForeignOwnerThroughHelper() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        assertThatThrownBy(() -> Ownership.requireOwned(product, VENDOR_B))
                .isInstanceOf(ProductNotFoundException.class);
        assertThat(Ownership.requireOwned(product, VENDOR_A)).isSameAs(product);
    }

    private static CreateProductRequest createRequest(String sku, Integer lowStock, BigDecimal mrp) {
        return new CreateProductRequest(sku, " boAt Airdopes 141 ", "TWS earbuds", "boAt", new BigDecimal("1299.00"),
                mrp, AUDIO, 50, lowStock, List.of(new ProductAttributeRequest("Color", "Bold Black"),
                new ProductAttributeRequest("Battery Life", "42 hours")));
    }

    private static UpdateProductRequest updateRequest(String categoryId) {
        return new UpdateProductRequest("boAt Airdopes 141 ANC", null, " ", new BigDecimal("1499.00"),
                new BigDecimal("4990.00"), categoryId, List.of(new ProductAttributeRequest("ANC", "32 dB")));
    }
}
