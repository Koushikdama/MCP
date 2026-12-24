package com.shopmcp.product.controller;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.ELECTRONICS;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.product.dto.request.SearchScope;
import com.shopmcp.product.dto.response.AvailabilityResponse;
import com.shopmcp.product.dto.response.CategoryResponse;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ProductSummaryResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.CategoryNotFoundException;
import com.shopmcp.product.exception.DownstreamTimeoutException;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.mapper.CategoryMapper;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.service.CatalogViewer;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.web.PageQuery;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class PublicCatalogControllerTest extends ControllerTestSupport {

    private static final String STORE_MANAGE = "store:manage";

    @Test
    void categoryTreeIsPublic() {
        CategoryResponse audio = CategoryMapper.toLeafResponse(TestData.child(AUDIO, ELECTRONICS, "Audio", "audio"));
        when(categoryService.findActiveTree()).thenReturn(Flux.just(audio));

        webTestClient.get().uri("/api/categories")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].slug").isEqualTo("audio");
    }

    @Test
    void unknownCategoryIsNotFound() {
        when(categoryService.findActiveById(AUDIO)).thenReturn(Mono.error(new CategoryNotFoundException(AUDIO)));

        webTestClient.get().uri("/api/categories/{id}", AUDIO)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath(CODE).isEqualTo("CATEGORY_NOT_FOUND");
    }

    @Test
    void malformedCategoryIdIsValidationFailure() {
        webTestClient.get().uri("/api/categories/{id}", "not-a-uuid")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
        verifyNoInteractions(categoryService);
    }

    @Test
    void searchBindsCriteria() {
        PageQuery pageQuery = PageQuery.of(0, 20);
        when(productQueryService.search(any(), any())).thenReturn(Mono.just(PageResponse.of(
                List.of(ProductMapper.toSummary(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO), null, null, null)),
                pageQuery, 1)));

        webTestClient.get().uri("/api/products?q=earbuds&categoryId={c}&minPrice=100&maxPrice=5000&sort=price,asc",
                        AUDIO)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].id").isEqualTo(PRODUCT_ID)
                .jsonPath("$.content[0].inStock").isEmpty()
                .jsonPath("$.content[0].status").doesNotExist()
                .jsonPath("$.content[0].sku").doesNotExist();
        verify(productQueryService).search(argThat(criteria -> "earbuds".equals(criteria.q())
                && AUDIO.equals(criteria.categoryId()) && "price,asc".equals(criteria.sort())),
                eq(CatalogViewer.publicOnly()));
    }

    @Test
    void searchWithProductsReadUsesFullView() {
        Product hidden = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(productQueryService.search(any(), eq(CatalogViewer.everything()))).thenReturn(Mono.just(PageResponse.of(
                List.of(ProductMapper.toFullSummary(hidden, null, null, null)), PageQuery.of(0, 20), 1)));

        webTestClient.get().uri("/api/products?status=INACTIVE&vendorId={v}&sort=updatedAt,desc", VENDOR_A)
                .headers(gateway("products:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].status").isEqualTo("INACTIVE")
                .jsonPath("$.content[0].vendorId").isEqualTo(VENDOR_A)
                .jsonPath("$.content[0].vendorActive").isEqualTo(true)
                .jsonPath("$.content[0].sku").exists();
        verify(productQueryService).search(argThat(criteria -> criteria.status() == ProductStatus.INACTIVE
                && VENDOR_A.equals(criteria.vendorId())), eq(CatalogViewer.everything()));
    }

    @Test
    void shoppingStoreManagerIsRecognisedWithoutVendorId() {
        when(vendorContextService.requireApprovedVendor(any()))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));
        when(productQueryService.search(any(), any())).thenReturn(Mono.just(emptyPage()));

        webTestClient.mutateWith(asVendor(USER_A))
                .get().uri("/api/products")
                .headers(gateway("categories:manage", STORE_MANAGE))
                .exchange()
                .expectStatus().isOk();
        verify(productQueryService).search(any(), eq(CatalogViewer.owner(VENDOR_A)));
    }

    @Test
    void shopStaysOpenForVendorsWhenVendorServiceIsDown() {
        when(vendorContextService.requireApprovedVendor(any()))
                .thenReturn(Mono.error(new DownstreamTimeoutException("vendor-service", null)));
        when(productQueryService.search(any(), any())).thenReturn(Mono.just(emptyPage()));

        webTestClient.mutateWith(asVendor(USER_A))
                .get().uri("/api/products")
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk();
        verify(productQueryService).search(any(), eq(CatalogViewer.publicOnly()));
    }

    @Test
    void visitorsCanSearchWithABody() {
        when(productQueryService.find(any(), any())).thenReturn(Mono.just(emptyPage()));

        webTestClient.post().uri("/api/products/search")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"q\":\"earbuds\",\"createdFrom\":\"2026-12-01T00:00:00Z\",\"page\":0,\"size\":10}")
                .exchange()
                .expectStatus().isOk();
        verify(productQueryService).find(argThat(request -> request.scope() == SearchScope.CATALOG
                && request.createdFrom() != null && request.size() == 10), eq(CatalogViewer.publicOnly()));
    }

    @Test
    void myStoreSearchNeedsAStore() {
        webTestClient.post().uri("/api/products/search")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"scope\":\"MY_STORE\"}")
                .exchange()
                .expectStatus().isUnauthorized();
        webTestClient.mutateWith(asStaff()).post().uri("/api/products/search")
                .headers(gateway("products:read"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"scope\":\"MY_STORE\"}")
                .exchange()
                .expectStatus().isForbidden();
        verifyNoInteractions(productQueryService);
    }

    @Test
    void searchBodyIsValidated() {
        for (String body : List.of("{\"size\":101}", "{\"vendorId\":\"x\"}", "{\"minPrice\":9,\"maxPrice\":1}")) {
            webTestClient.post().uri("/api/products/search")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus().isBadRequest()
                    .expectBody().jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    void storeManagerSearchingByVendorIdGetsOwnerViewer() {
        when(vendorContextService.requireApprovedVendor(argThat(user -> USER_A.equals(user.userId()))))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));
        when(productQueryService.search(any(), any())).thenReturn(Mono.just(emptyPage()));

        webTestClient.mutateWith(asVendor(USER_A))
                .get().uri("/api/products?vendorId={v}&status=INACTIVE&sort=updatedAt,desc", VENDOR_A)
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk();
        verify(productQueryService).search(argThat(criteria -> VENDOR_A.equals(criteria.vendorId())
                && criteria.status() == ProductStatus.INACTIVE), eq(CatalogViewer.owner(VENDOR_A)));
    }

    @Test
    void unapprovedStoreManagerStaysPublic() {
        when(vendorContextService.requireApprovedVendor(any())).thenReturn(Mono.error(new VendorNotActiveException()));
        when(productQueryService.search(any(), any())).thenReturn(Mono.just(emptyPage()));

        webTestClient.mutateWith(asVendor(USER_A))
                .get().uri("/api/products?vendorId={v}", VENDOR_A)
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk();
        verify(productQueryService).search(any(), eq(CatalogViewer.publicOnly()));
    }

    @Test
    void storeManagerDetailGetsOwnerViewer() {
        Product hidden = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(vendorContextService.requireApprovedVendor(argThat(user -> USER_A.equals(user.userId()))))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));
        when(productQueryService.findById(PRODUCT_ID, CatalogViewer.owner(VENDOR_A))).thenReturn(Mono.just(
                ProductMapper.toFullDetail(hidden, null, List.of(), null, AvailabilityResponse.unknown())));

        webTestClient.mutateWith(asVendor(USER_A))
                .get().uri("/api/products/{id}", PRODUCT_ID)
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE");
    }

    @Test
    void storeManagerWithoutUserIdStaysPublic() {
        when(productQueryService.search(any(), any())).thenReturn(Mono.just(emptyPage()));

        webTestClient.get().uri("/api/products?vendorId={v}", VENDOR_A)
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk();
        verify(productQueryService).search(any(), eq(CatalogViewer.publicOnly()));
        verifyNoInteractions(vendorContextService);
    }

    @Test
    void detailWithoutPermissionUsesPublicView() {
        when(productQueryService.findById(PRODUCT_ID, CatalogViewer.publicOnly())).thenReturn(Mono.just(
                ProductMapper.toDetail(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO), null, List.of(), null,
                        AvailabilityResponse.unknown())));

        webTestClient.get().uri("/api/products/{id}", PRODUCT_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(PRODUCT_ID)
                .jsonPath("$.status").doesNotExist()
                .jsonPath("$.vendorActive").doesNotExist();
    }

    @Test
    void detailWithProductsReadShowsHiddenProduct() {
        Product hidden = TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withStatus(ProductStatus.INACTIVE,
                TestData.NOW);
        when(productQueryService.findById(PRODUCT_ID, CatalogViewer.everything())).thenReturn(Mono.just(
                ProductMapper.toFullDetail(hidden, null, List.of(), null, AvailabilityResponse.unknown())));

        webTestClient.get().uri("/api/products/{id}", PRODUCT_ID)
                .headers(gateway("products:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE")
                .jsonPath("$.vendorId").isEqualTo(VENDOR_A);
    }

    @Test
    void invertedPriceRangeIsRejected() {
        webTestClient.get().uri("/api/products?minPrice=500&maxPrice=100")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("maxPrice");
    }

    @Test
    void oversizedPageIsRejected() {
        webTestClient.get().uri("/api/products?size=101")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void unsupportedSortIsRejected() {
        webTestClient.get().uri("/api/products?sort=vendorId,asc")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void hiddenProductIsNotFound() {
        when(productQueryService.findById(PRODUCT_ID, CatalogViewer.publicOnly()))
                .thenReturn(Mono.error(new ProductNotFoundException(PRODUCT_ID)));

        webTestClient.get().uri("/api/products/{id}", PRODUCT_ID)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.NOT_FOUND)
                .expectBody()
                .jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
    }

    private static PageResponse<ProductSummaryResponse> emptyPage() {
        return PageResponse.of(List.of(), PageQuery.of(0, 20), 0);
    }
}
