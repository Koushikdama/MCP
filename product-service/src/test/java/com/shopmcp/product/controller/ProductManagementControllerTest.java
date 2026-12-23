package com.shopmcp.product.controller;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.USER_B;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.dto.InventoryDto;
import com.shopmcp.product.dto.response.ManagedProductResponse;
import com.shopmcp.product.dto.response.ProductImageResponse;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.ErrorCode;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ShopException;
import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.service.ImageUploadCommand;
import com.shopmcp.product.support.TestData;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Mono;

class ProductManagementControllerTest extends ControllerTestSupport {

    private static final String PRODUCTS = "/api/products";
    private static final String IMAGES = "/api/products/{productId}/images";
    private static final String STORE_MANAGE = "store:manage";
    private static final String IMAGE_ID = "3a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";
    private static final String IMAGE_URL = "https://raw.githubusercontent.com/o/r/main/products/x.jpg";
    private static final int OVERSIZED_PART_BYTES = 3 * 1024 * 1024 + 1;
    private static final String CREATE_BODY = """
            {"sku":"acme-eb-141","name":"Acme Earbuds","description":"Wireless earbuds","brand":"Acme",
             "price":1299.00,"mrp":4490.00,"categoryId":"%s","initialStock":50}
            """.formatted(AUDIO);

    @Test
    void anonymousCreateIsUnauthorized() {
        webTestClient.post().uri(PRODUCTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CREATE_BODY)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath(CODE).isEqualTo("UNAUTHORIZED");
        verifyNoInteractions(productManagementService);
    }

    @Test
    void createReturnsCreatedWithLocation() {
        ManagedProductResponse response = ProductMapper.toManaged(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO), null,
                new InventoryDto(PRODUCT_ID, VENDOR_A, 50, 0, 5));
        when(productManagementService.create(argThat(user -> USER_A.equals(user.userId())),
                argThat(request -> "acme-eb-141".equals(request.sku())))).thenReturn(Mono.just(response));

        webTestClient.mutateWith(asVendor(USER_A))
                .post().uri(PRODUCTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CREATE_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().location("/api/products/" + PRODUCT_ID)
                .expectBody()
                .jsonPath("$.inventory.availableQuantity").isEqualTo(50);
    }

    @Test
    void createRejectsMrpBelowPrice() {
        webTestClient.mutateWith(asVendor(USER_A))
                .post().uri(PRODUCTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CREATE_BODY.replace("4490.00", "999.00"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("mrp");
        verifyNoInteractions(productManagementService);
    }

    @Test
    void createReportsInactiveVendor() {
        when(productManagementService.create(any(), any())).thenReturn(Mono.error(new VendorNotActiveException()));

        webTestClient.mutateWith(asVendor(USER_A))
                .post().uri(PRODUCTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CREATE_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VENDOR_NOT_ACTIVE");
    }

    @Test
    void foreignProductStatusChangeIsNotFound() {
        when(productManagementService.changeStatus(any(), eq(PRODUCT_ID), any()))
                .thenReturn(Mono.error(new ProductNotFoundException(PRODUCT_ID)));

        webTestClient.mutateWith(asVendor(USER_B))
                .patch().uri(PRODUCTS + "/{id}/status", PRODUCT_ID)
                .headers(gateway(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\"}")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
    }

    @Test
    void statusChangePassesGatewayPermissionsToTheService() {
        when(productManagementService.changeStatus(argThat(user -> USER_A.equals(user.userId())
                        && user.permissions().contains(STORE_MANAGE)), eq(PRODUCT_ID),
                argThat(request -> request.status() == ProductStatus.INACTIVE)))
                .thenReturn(Mono.just(ProductMapper.toManaged(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO)
                        .withStatus(ProductStatus.INACTIVE, TestData.NOW), null, null)));

        webTestClient.mutateWith(asVendor(USER_A))
                .patch().uri(PRODUCTS + "/{id}/status", PRODUCT_ID)
                .headers(gateway(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("INACTIVE");
    }

    @Test
    void statusChangeWithoutModerationOrStorePermissionIsForbidden() {
        when(productManagementService.changeStatus(any(), eq(PRODUCT_ID), any()))
                .thenReturn(Mono.error(new ShopException(ErrorCode.FORBIDDEN, "Not allowed.")));

        webTestClient.mutateWith(asVendor(USER_B))
                .patch().uri(PRODUCTS + "/{id}/status", PRODUCT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"INACTIVE\"}")
                .exchange()
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath(CODE).isEqualTo("FORBIDDEN");
    }

    @Test
    void updateWithoutAttributesNamesTheField() {
        webTestClient.mutateWith(asVendor(USER_A))
                .put().uri(PRODUCTS + "/{id}", PRODUCT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"Acme Earbuds\",\"price\":999.00,\"categoryId\":\"" + AUDIO + "\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("attributes");
        verifyNoInteractions(productManagementService);
    }

    @Test
    void updateWithMalformedIdIsValidationFailure() {
        webTestClient.mutateWith(asVendor(USER_A))
                .put().uri(PRODUCTS + "/{id}", "not-a-uuid")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"name\":\"Acme Earbuds\",\"price\":999.00,\"categoryId\":\"" + AUDIO
                        + "\",\"attributes\":[]}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("productId");
        verifyNoInteractions(productManagementService);
    }

    @Test
    void unknownStatusValueIsBadRequest() {
        webTestClient.mutateWith(asVendor(USER_A))
                .patch().uri(PRODUCTS + "/{id}/status", PRODUCT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":\"DELETED\"}")
                .exchange()
                .expectStatus().isBadRequest();
        verifyNoInteractions(productManagementService);
    }

    @Test
    void uploadPassesStreamedContentAndAltText() {
        AtomicReference<String> received = new AtomicReference<>();
        when(productImageService.upload(any(), eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            ImageUploadCommand command = invocation.getArgument(2);
            return DataBufferUtils.join(command.content()).map(buffer -> {
                received.set(readAndRelease(buffer));
                return new ProductImageResponse(IMAGE_ID, IMAGE_URL, "image/jpeg", received.get().length(),
                        command.altText(), true, 0, TestData.NOW);
            });
        });

        webTestClient.mutateWith(asVendor(USER_A))
                .post().uri(IMAGES, PRODUCT_ID)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(multipart("jpeg-bytes".getBytes(StandardCharsets.UTF_8),
                        "Front view")))
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().location(IMAGE_URL)
                .expectBody()
                .jsonPath("$.altText").isEqualTo("Front view")
                .jsonPath("$.primary").isEqualTo(true);
        assertThat(received.get()).isEqualTo("jpeg-bytes");
    }

    @Test
    void uploadWithoutFileIsInvalidImage() {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("altText", "Front view");

        webTestClient.mutateWith(asVendor(USER_A))
                .post().uri(IMAGES, PRODUCT_ID)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(builder.build()))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(CODE).isEqualTo("INVALID_IMAGE");
        verifyNoInteractions(productImageService);
    }

    @Test
    void oversizedPartIsTooLarge() {
        webTestClient.mutateWith(asVendor(USER_A))
                .post().uri(IMAGES, PRODUCT_ID)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(multipart(new byte[OVERSIZED_PART_BYTES], null)))
                .exchange()
                .expectStatus().isEqualTo(413)
                .expectBody()
                .jsonPath(CODE).isEqualTo("IMAGE_TOO_LARGE");
        verifyNoInteractions(productImageService);
    }

    @Test
    void deleteImageReturnsNoContent() {
        when(productImageService.delete(any(), eq(PRODUCT_ID), eq(IMAGE_ID))).thenReturn(Mono.empty());

        webTestClient.mutateWith(asVendor(USER_A))
                .delete().uri(IMAGES + "/{imageId}", PRODUCT_ID, IMAGE_ID)
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void foreignImageChangesAreNotFound() {
        when(productImageService.upload(any(), eq(PRODUCT_ID), any()))
                .thenReturn(Mono.error(new ProductNotFoundException(PRODUCT_ID)));
        when(productImageService.delete(any(), eq(PRODUCT_ID), eq(IMAGE_ID)))
                .thenReturn(Mono.error(new ProductNotFoundException(PRODUCT_ID)));
        when(productImageService.setPrimary(any(), eq(PRODUCT_ID), eq(IMAGE_ID)))
                .thenReturn(Mono.error(new ProductNotFoundException(PRODUCT_ID)));

        webTestClient.mutateWith(asVendor(USER_B))
                .post().uri(IMAGES, PRODUCT_ID)
                .headers(gateway(STORE_MANAGE))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(multipart("jpeg-bytes".getBytes(StandardCharsets.UTF_8),
                        null)))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath(CODE).isEqualTo("PRODUCT_NOT_FOUND");
        webTestClient.mutateWith(asVendor(USER_B))
                .delete().uri(IMAGES + "/{imageId}", PRODUCT_ID, IMAGE_ID)
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isNotFound();
        webTestClient.mutateWith(asVendor(USER_B))
                .patch().uri(IMAGES + "/{imageId}/primary", PRODUCT_ID, IMAGE_ID)
                .headers(gateway(STORE_MANAGE))
                .exchange()
                .expectStatus().isNotFound();
    }

    private static MultiValueMap<String, HttpEntity<?>> multipart(byte[] content, String altText) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return "front.jpg";
            }
        }).contentType(MediaType.IMAGE_JPEG);
        if (altText != null) {
            builder.part("altText", altText);
        }
        return builder.build();
    }

    private static String readAndRelease(DataBuffer buffer) {
        try {
            return buffer.toString(StandardCharsets.UTF_8);
        } finally {
            DataBufferUtils.release(buffer);
        }
    }
}
