package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.ELECTRONICS;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static com.shopmcp.product.support.TestData.VENDOR_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.dto.AvailabilityDto;
import com.shopmcp.product.dto.request.ProductSearchCriteria;
import com.shopmcp.product.dto.request.ProductSearchRequest;
import com.shopmcp.product.dto.request.SearchScope;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.repository.ProductFilter;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.ProductSortField;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.web.PageQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ProductQueryServiceTest {

    @Mock
    private ProductRepository productRepository;
    @Mock
    private CategoryService categoryService;
    @Mock
    private CatalogEnrichmentService enrichmentService;

    private ProductQueryService service;

    @BeforeEach
    void setUp() {
        service = new ProductQueryService(productRepository, categoryService, enrichmentService);
    }

    @Test
    void degradedInventoryGivesUnknownStock() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), eq(ProductSortField.CREATED_AT), eq(true), any()))
                .thenReturn(Flux.just(product));
        when(productRepository.count(any())).thenReturn(Mono.just(1L));
        when(categoryService.findAllById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.vendorsById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(any())).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.search(criteria(null, null, null, null, null), CatalogViewer.publicOnly()))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(1);
                    assertThat(page.content().getFirst().inStock()).isNull();
                    assertThat(page.content().getFirst().vendor().storeName()).isNull();
                    assertThat(page.content().getFirst().discountPercent()).isEqualTo(71);
                })
                .verifyComplete();
    }

    @Test
    void missingInventoryRecordMeansOutOfStock() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), any(), anyBoolean(), any())).thenReturn(Flux.just(product));
        when(productRepository.count(any())).thenReturn(Mono.just(1L));
        when(categoryService.findAllById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.vendorsById(any())).thenReturn(Mono.just(Map.of(VENDOR_A,
                TestData.vendor(VENDOR_A, "u", "APPROVED"))));
        when(enrichmentService.availabilityById(any())).thenReturn(Mono.just(Optional.of(Map.of())));

        StepVerifier.create(service.search(criteria(null, null, null, null, null), CatalogViewer.publicOnly()))
                .assertNext(page -> {
                    assertThat(page.content().getFirst().inStock()).isFalse();
                    assertThat(page.content().getFirst().vendor().storeName()).isEqualTo("Acme Audio");
                })
                .verifyComplete();
    }

    @Test
    void priceRangeDefaultsToPriceSortAndUsesMinorUnits() {
        when(categoryService.searchableCategoryIds(ELECTRONICS)).thenReturn(Mono.just(List.of(ELECTRONICS, AUDIO)));
        when(productRepository.search(any(), eq(ProductSortField.PRICE), eq(false), any())).thenReturn(Flux.empty());
        when(productRepository.count(any())).thenReturn(Mono.just(0L));

        StepVerifier.create(service.search(criteria("boat", ELECTRONICS, null, new BigDecimal("2000"), null),
                        CatalogViewer.publicOnly()))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();

        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).count(filter.capture());
        assertThat(filter.getValue().maxPriceMinor()).isEqualTo(200_000L);
        assertThat(filter.getValue().token()).isEqualTo("boat");
        assertThat(filter.getValue().status()).isEqualTo(ProductStatus.ACTIVE);
        assertThat(filter.getValue().vendorActive()).isTrue();
        assertThat(filter.getValue().categoryIds()).containsExactly(ELECTRONICS, AUDIO);
        verify(enrichmentService, never()).availabilityById(any());
    }

    @Test
    void priceRangeWithNonPriceSortIsRejected() {
        StepVerifier.create(service.search(criteria(null, null, BigDecimal.ONE, null, "createdAt,desc"),
                        CatalogViewer.publicOnly()))
                .expectError(ValidationException.class)
                .verify();
        verify(productRepository, never()).search(any(), any(), anyBoolean(), any());
    }

    @Test
    void queryWithoutUsableWordReturnsEmptyPage() {
        StepVerifier.create(service.search(criteria("a b", null, null, null, null), CatalogViewer.publicOnly()))
                .assertNext(page -> assertThat(page.totalElements()).isZero())
                .verifyComplete();
        verify(productRepository, never()).count(any());
    }

    @Test
    void unknownCategoryReturnsEmptyPage() {
        when(categoryService.searchableCategoryIds(AUDIO)).thenReturn(Mono.empty());

        StepVerifier.create(service.search(criteria(null, AUDIO, null, null, null), CatalogViewer.publicOnly()))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();
    }

    @Test
    void hiddenProductDetailIsNotFound() {
        Product inactive = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(inactive));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.publicOnly()))
                .expectError(ProductNotFoundException.class)
                .verify();
    }

    @Test
    void detailCarriesAvailabilityAndBreadcrumb() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(categoryService.trail(AUDIO)).thenReturn(Mono.just(new CategoryTrail(
                TestData.child(AUDIO, ELECTRONICS, "Audio", "audio"), List.of())));
        when(enrichmentService.vendorsById(List.of(VENDOR_A))).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(List.of(PRODUCT_ID))).thenReturn(Mono.just(Optional.of(Map.of(
                PRODUCT_ID, new AvailabilityDto(PRODUCT_ID, 48, true)))));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.publicOnly()))
                .assertNext(detail -> {
                    assertThat(detail.availability().availableQuantity()).isEqualTo(48);
                    assertThat(detail.availability().inStock()).isTrue();
                    assertThat(detail.category().slug()).isEqualTo("audio");
                    assertThat(detail.vendor().id()).isEqualTo(VENDOR_A);
                })
                .verifyComplete();
    }

    @Test
    void pageQueryOffsetIsPassedThrough() {
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), any(), anyBoolean(), eq(new PageQuery(2, 5)))).thenReturn(Flux.empty());
        when(productRepository.count(any())).thenReturn(Mono.just(11L));

        StepVerifier.create(service.search(new ProductSearchCriteria(null, null, null, null, null, null, 2, 5, "name"),
                        CatalogViewer.publicOnly()))
                .assertNext(page -> {
                    assertThat(page.totalPages()).isEqualTo(3);
                    assertThat(page.last()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void publicViewRejectsManagedSortField() {
        StepVerifier.create(service.search(criteria(null, null, null, null, "updatedAt,desc"), CatalogViewer.publicOnly()))
                .expectError(ValidationException.class)
                .verify();
        verify(productRepository, never()).search(any(), any(), anyBoolean(), any());
    }

    @Test
    void publicViewIgnoresStatusFilter() {
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), any(), anyBoolean(), any())).thenReturn(Flux.empty());
        when(productRepository.count(any())).thenReturn(Mono.just(0L));

        StepVerifier.create(service.search(new ProductSearchCriteria(null, ProductStatus.INACTIVE, null, null, null,
                        null, null, null, null), CatalogViewer.publicOnly()))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();

        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).count(filter.capture());
        assertThat(filter.getValue().status()).isEqualTo(ProductStatus.ACTIVE);
        assertThat(filter.getValue().vendorActive()).isTrue();
    }

    @Test
    void fullViewSearchesEveryStatusWithManagedFields() {
        Product hidden = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), eq(ProductSortField.UPDATED_AT), eq(true), any()))
                .thenReturn(Flux.just(hidden));
        when(productRepository.count(any())).thenReturn(Mono.just(1L));
        when(categoryService.findAllById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.vendorsById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(any())).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.search(new ProductSearchCriteria("acme", null, null, VENDOR_A, null, null, null,
                        null, "updatedAt,desc"), CatalogViewer.everything()))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(1);
                    assertThat(page.content().getFirst().status()).isEqualTo("INACTIVE");
                    assertThat(page.content().getFirst().vendorId()).isEqualTo(VENDOR_A);
                    assertThat(page.content().getFirst().sku()).isEqualTo(hidden.sku());
                    assertThat(page.content().getFirst().vendorActive()).isTrue();
                })
                .verifyComplete();

        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).count(filter.capture());
        assertThat(filter.getValue().status()).isNull();
        assertThat(filter.getValue().vendorActive()).isNull();
        assertThat(filter.getValue().vendorId()).isEqualTo(VENDOR_A);
        assertThat(filter.getValue().tokenScope()).isEqualTo(ProductFilter.TokenScope.MANAGEMENT);
    }

    @Test
    void fullViewAppliesStatusFilter() {
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), any(), anyBoolean(), any())).thenReturn(Flux.empty());
        when(productRepository.count(any())).thenReturn(Mono.just(0L));

        StepVerifier.create(service.search(new ProductSearchCriteria(null, ProductStatus.INACTIVE, null, null, null,
                        null, null, null, null), CatalogViewer.everything()))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();

        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).count(filter.capture());
        assertThat(filter.getValue().status()).isEqualTo(ProductStatus.INACTIVE);
    }

    @Test
    void fullViewShowsHiddenProductDetail() {
        Product inactive = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(inactive));
        when(categoryService.trail(AUDIO)).thenReturn(Mono.just(CategoryTrail.missing()));
        when(enrichmentService.vendorsById(List.of(VENDOR_A))).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(List.of(PRODUCT_ID))).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.everything()))
                .assertNext(detail -> {
                    assertThat(detail.status()).isEqualTo("INACTIVE");
                    assertThat(detail.vendorActive()).isTrue();
                    assertThat(detail.vendorId()).isEqualTo(VENDOR_A);
                })
                .verifyComplete();
    }

    @Test
    void publicDetailOmitsManagedFields() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(categoryService.trail(AUDIO)).thenReturn(Mono.just(CategoryTrail.missing()));
        when(enrichmentService.vendorsById(List.of(VENDOR_A))).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(List.of(PRODUCT_ID))).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.publicOnly()))
                .assertNext(detail -> {
                    assertThat(detail.status()).isNull();
                    assertThat(detail.vendorActive()).isNull();
                    assertThat(detail.vendorId()).isNull();
                })
                .verifyComplete();
    }

    @Test
    void ownerSearchOfOwnStoreSeesEveryStatusWithManagedFields() {
        Product hidden = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), eq(ProductSortField.UPDATED_AT), eq(false), any()))
                .thenReturn(Flux.just(hidden));
        when(productRepository.count(any())).thenReturn(Mono.just(1L));
        when(categoryService.findAllById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.vendorsById(any())).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(any())).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.search(new ProductSearchCriteria("acme", ProductStatus.INACTIVE, null, VENDOR_A,
                        null, null, null, null, "updatedAt,asc"), CatalogViewer.owner(VENDOR_A)))
                .assertNext(page -> {
                    assertThat(page.content().getFirst().status()).isEqualTo("INACTIVE");
                    assertThat(page.content().getFirst().sku()).isEqualTo(hidden.sku());
                })
                .verifyComplete();

        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).count(filter.capture());
        assertThat(filter.getValue().status()).isEqualTo(ProductStatus.INACTIVE);
        assertThat(filter.getValue().vendorActive()).isNull();
        assertThat(filter.getValue().vendorId()).isEqualTo(VENDOR_A);
        assertThat(filter.getValue().tokenScope()).isEqualTo(ProductFilter.TokenScope.MANAGEMENT);
    }

    @Test
    void ownerSearchOfAnotherStoreStaysPublic() {
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), any(), anyBoolean(), any())).thenReturn(Flux.empty());
        when(productRepository.count(any())).thenReturn(Mono.just(0L));

        StepVerifier.create(service.search(new ProductSearchCriteria(null, ProductStatus.INACTIVE, null, VENDOR_B,
                        null, null, null, null, null), CatalogViewer.owner(VENDOR_A)))
                .assertNext(page -> assertThat(page.content()).isEmpty())
                .verifyComplete();

        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).count(filter.capture());
        assertThat(filter.getValue().status()).isEqualTo(ProductStatus.ACTIVE);
        assertThat(filter.getValue().vendorActive()).isTrue();
        assertThat(filter.getValue().vendorId()).isEqualTo(VENDOR_B);
        assertThat(filter.getValue().tokenScope()).isEqualTo(ProductFilter.TokenScope.CATALOG);
    }

    @Test
    void ownerSearchOfAnotherStoreRejectsManagedSortField() {
        StepVerifier.create(service.search(new ProductSearchCriteria(null, null, null, VENDOR_B, null, null, null,
                        null, "updatedAt,desc"), CatalogViewer.owner(VENDOR_A)))
                .expectError(ValidationException.class)
                .verify();
    }

    @Test
    void ownerSeesOwnHiddenProductDetail() {
        Product inactive = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(inactive));
        when(categoryService.trail(AUDIO)).thenReturn(Mono.just(CategoryTrail.missing()));
        when(enrichmentService.vendorsById(List.of(VENDOR_A))).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(List.of(PRODUCT_ID))).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.owner(VENDOR_A)))
                .assertNext(detail -> {
                    assertThat(detail.status()).isEqualTo("INACTIVE");
                    assertThat(detail.vendorId()).isEqualTo(VENDOR_A);
                })
                .verifyComplete();
    }

    @Test
    void anotherStoresHiddenProductDetailIsNotFound() {
        Product inactive = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(inactive));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.owner(VENDOR_B)))
                .expectError(ProductNotFoundException.class)
                .verify();
    }

    @Test
    void anotherStoresVisibleProductDetailOmitsManagedFields() {
        Product product = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO);
        when(productRepository.findById(PRODUCT_ID)).thenReturn(Mono.just(product));
        when(categoryService.trail(AUDIO)).thenReturn(Mono.just(CategoryTrail.missing()));
        when(enrichmentService.vendorsById(List.of(VENDOR_A))).thenReturn(Mono.just(Map.of()));
        when(enrichmentService.availabilityById(List.of(PRODUCT_ID))).thenReturn(Mono.just(Optional.empty()));

        StepVerifier.create(service.findById(PRODUCT_ID, CatalogViewer.owner(VENDOR_B)))
                .assertNext(detail -> assertThat(detail.status()).isNull())
                .verifyComplete();
    }

    @Test
    void shoppingVendorDoesNotSeeTheirOwnProducts() {
        assertThat(filterOf(request(SearchScope.CATALOG, null, null, null, null, null), CatalogViewer.owner(VENDOR_A)))
                .satisfies(filter -> {
                    assertThat(filter.excludedVendorId()).isEqualTo(VENDOR_A);
                    assertThat(filter.status()).isEqualTo(ProductStatus.ACTIVE);
                });
    }

    @Test
    void administratorsAndOtherStorePagesExcludeNothing() {
        assertThat(filterOf(request(SearchScope.CATALOG, null, null, null, null, null), CatalogViewer.everything())
                .excludedVendorId()).isNull();
        assertThat(filterOf(request(SearchScope.CATALOG, VENDOR_B, null, null, null, null),
                CatalogViewer.owner(VENDOR_A)).excludedVendorId()).isNull();
    }

    @Test
    void myStoreScopeUsesTheCallersStoreAndDateRange() {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-31T00:00:00Z");

        ProductFilter filter = filterOf(request(SearchScope.MY_STORE, null, null, from, to, null),
                CatalogViewer.owner(VENDOR_A));

        assertThat(filter.vendorId()).isEqualTo(VENDOR_A);
        assertThat(filter.excludedVendorId()).isNull();
        assertThat(filter.status()).isNull();
        assertThat(filter.createdFrom()).isEqualTo(from);
        assertThat(filter.createdTo()).isEqualTo(to);
    }

    @Test
    void invalidSearchCombinationsAreRejected() {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        List<ProductSearchRequest> invalid = List.of(
                request(SearchScope.MY_STORE, VENDOR_B, null, null, null, null),
                request(SearchScope.CATALOG, null, BigDecimal.ONE, from, null, null),
                request(SearchScope.CATALOG, null, null, from, from, null),
                request(SearchScope.CATALOG, null, null, from, null, "name,asc"));

        invalid.forEach(request -> StepVerifier.create(service.find(request, CatalogViewer.owner(VENDOR_A)))
                .expectError(ValidationException.class)
                .verify());
    }

    private ProductFilter filterOf(ProductSearchRequest request, CatalogViewer viewer) {
        when(categoryService.searchableCategoryIds(null)).thenReturn(Mono.just(List.of()));
        when(productRepository.search(any(), any(), anyBoolean(), any())).thenReturn(Flux.empty());
        when(productRepository.count(any())).thenReturn(Mono.just(0L));
        StepVerifier.create(service.find(request, viewer)).expectNextCount(1).verifyComplete();
        ArgumentCaptor<ProductFilter> filter = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository, atLeastOnce()).count(filter.capture());
        return filter.getValue();
    }

    private static ProductSearchRequest request(SearchScope scope, String vendorId, BigDecimal minPrice, Instant from,
                                                Instant to, String sort) {
        return new ProductSearchRequest(scope, null, null, null, vendorId, minPrice, null, from, to, null, null, sort);
    }

    private static ProductSearchCriteria criteria(String q, String categoryId, BigDecimal minPrice,
                                                  BigDecimal maxPrice, String sort) {
        return new ProductSearchCriteria(q, null, categoryId, null, minPrice, maxPrice, null, null, sort);
    }
}
