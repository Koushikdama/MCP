package com.shopmcp.product.controller;

import com.shopmcp.product.config.OpenApiConfig;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.dto.response.ProductImageResponse;
import com.shopmcp.product.exception.ImageTooLargeException;
import com.shopmcp.product.exception.InvalidImageException;
import com.shopmcp.product.security.CurrentUserResolver;
import com.shopmcp.product.service.ImageUploadCommand;
import com.shopmcp.product.service.ProductImageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.util.Optional;
import org.hibernate.validator.constraints.UUID;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/products/{productId}/images")
@Tag(name = "product-images")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class ProductImageController {

    private static final String FILE_PART = "file";
    private static final String ALT_TEXT_PART = "altText";
    private static final String MISSING_FILE = "The 'file' part is required.";

    private final ProductImageService productImageService;
    private final CurrentUserResolver currentUserResolver;
    private final long maxImageSizeBytes;

    public ProductImageController(ProductImageService productImageService,
                                  CurrentUserResolver currentUserResolver, ProductProperties properties) {
        this.productImageService = productImageService;
        this.currentUserResolver = currentUserResolver;
        this.maxImageSizeBytes = properties.images().maxSizeBytes();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload product image",
            description = "Stores a JPEG, PNG or WEBP image of at most 2 MB for a product in the caller's own store.")
    public Mono<ResponseEntity<ProductImageResponse>> upload(
            @PathVariable @UUID String productId,
            @RequestPart(name = FILE_PART, required = false) Mono<FilePart> file,
            @RequestPart(name = ALT_TEXT_PART, required = false) Mono<String> altText) {
        Mono<FilePart> requiredFile = file.switchIfEmpty(Mono.error(() -> new InvalidImageException(MISSING_FILE)));
        Mono<Optional<String>> optionalAltText = altText.map(Optional::of).defaultIfEmpty(Optional.empty());
        return Mono.zip(requiredFile, optionalAltText)
                .onErrorMap(ProductImageController::exceedsPartLimit,
                        error -> new ImageTooLargeException(maxImageSizeBytes))
                .flatMap(parts -> currentUserResolver.currentUser()
                        .flatMap(user -> productImageService.upload(user, productId,
                                new ImageUploadCommand(parts.getT1().content(), parts.getT2().orElse(null)))))
                .map(image -> ResponseEntity.created(URI.create(image.url())).body(image));
    }

    @DeleteMapping("/{imageId}")
    @Operation(summary = "Delete product image",
            description = "Removes the file from storage, then the record. Own store only.")
    public Mono<ResponseEntity<Void>> delete(@PathVariable @UUID String productId,
                                             @PathVariable @UUID String imageId) {
        return currentUserResolver.currentUser()
                .flatMap(user -> productImageService.delete(user, productId, imageId))
                .then(Mono.fromSupplier(() -> ResponseEntity.noContent().build()));
    }

    @PatchMapping("/{imageId}/primary")
    @Operation(summary = "Set primary image",
            description = "Makes the image the product's primary image. Own store only.")
    public Mono<ProductImageResponse> setPrimary(@PathVariable @UUID String productId,
                                                 @PathVariable @UUID String imageId) {
        return currentUserResolver.currentUser()
                .flatMap(user -> productImageService.setPrimary(user, productId, imageId));
    }

    private static boolean exceedsPartLimit(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof DataBufferLimitException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
