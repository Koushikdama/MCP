package com.shopmcp.product.controller;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.ELECTRONICS;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.product.dto.response.VisibilityUpdateResponse;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.CategoryNotEmptyException;
import com.shopmcp.product.mapper.CategoryMapper;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.support.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class ManagementAndInternalControllerTest extends ControllerTestSupport {

    private static final String CATEGORIES = "/api/categories";
    private static final String PRODUCT_STATUS = "/api/products/{id}/status";

    @Test
    void createsCategory() {
        when(categoryService.create(argThat(request -> "Audio".equals(request.name()))))
                .thenReturn(Mono.just(CategoryMapper.toLeafResponse(TestData.child(AUDIO, ELECTRONICS, "Audio",
                        "audio"))));

        webTestClient.mutateWith(asStaff())
                .post().uri(CATEGORIES)
                .headers(gateway("categories:manage"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"Audio\",\"parentId\":\"" + ELECTRONICS + "\"}")
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().location("/api/categories/" + AUDIO);
    }

    @Test
    void deleteSurfacesDomainConflict() {
        when(categoryService.delete(AUDIO))
                .thenReturn(Mono.error(new CategoryNotEmptyException("Category has products.")));

        webTestClient.mutateWith(asStaff())
                .delete().uri(CATEGORIES + "/{id}", AUDIO)
                .headers(gateway("categories:manage"))
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath(CODE).isEqualTo("CATEGORY_NOT_EMPTY");
    }

    @Test
    void updateWithMalformedIdIsValidationFailure() {
        webTestClient.mutateWith(asStaff())
                .put().uri(CATEGORIES + "/{id}", "not-a-uuid")
                .headers(gateway("categories:manage"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"Audio\",\"active\":true,\"displayOrder\":0}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
        verifyNoInteractions(categoryService);
    }

    @Test
    void anonymousModerationIsUnauthorized() {
        webTestClient.patch().uri(PRODUCT_STATUS, PRODUCT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\",\"reason\":\"Counterfeit\"}")
                .exchange()
                .expectStatus().isUnauthorized();
        verifyNoInteractions(productManagementService);
    }

    @Test
    void moderationRecordsTheCallerAndReturnsManagedProduct() {
        when(productManagementService.changeStatus(argThat(user -> "staff-1".equals(user.userId())), eq(PRODUCT_ID),
                argThat(request -> request.status() == ProductStatus.INACTIVE)))
                .thenReturn(Mono.just(ProductMapper.toManaged(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO)
                        .withStatus(ProductStatus.INACTIVE, TestData.NOW), null, null)));

        webTestClient.mutateWith(asStaff())
                .patch().uri(PRODUCT_STATUS, PRODUCT_ID)
                .headers(gateway("products:moderate"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\",\"reason\":\"Counterfeit\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE")
                .jsonPath("$.vendorId").isEqualTo(VENDOR_A);
    }

    @Test
    void moderationWithMalformedIdIsValidationFailure() {
        webTestClient.mutateWith(asStaff())
                .patch().uri(PRODUCT_STATUS, "not-a-uuid")
                .headers(gateway("products:moderate"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.errors[0].field").isEqualTo("productId");
        verifyNoInteractions(productManagementService);
    }

    @Test
    void internalBatchReturnsSnapshots() {
        when(internalProductService.findSnapshots(any())).thenReturn(Flux.just(
                ProductMapper.toSnapshot(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO))));

        webTestClient.post().uri("/internal/products/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productIds\":[\"" + PRODUCT_ID + "\"]}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].id").isEqualTo(PRODUCT_ID)
                .jsonPath("$[0].purchasable").isEqualTo(true);
    }

    @Test
    void internalBatchRejectsMalformedIds() {
        webTestClient.post().uri("/internal/products/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productIds\":[\"nope\"]}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void internalVisibilityUpdate() {
        when(internalProductService.updateVendorVisibility(eq(VENDOR_A), eq(false)))
                .thenReturn(Mono.just(new VisibilityUpdateResponse(3)));

        webTestClient.patch().uri("/internal/products/by-vendor/{id}/visibility", VENDOR_A)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"vendorActive\":false}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.updatedCount").isEqualTo(3);
    }
}
