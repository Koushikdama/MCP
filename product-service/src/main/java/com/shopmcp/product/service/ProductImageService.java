package com.shopmcp.product.service;

import com.shopmcp.product.client.ImageStorageClient;
import com.shopmcp.product.client.dto.StoreImageCommand;
import com.shopmcp.product.client.dto.StoredImage;
import com.shopmcp.product.config.GithubStorageProperties;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.dto.response.ProductImageResponse;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductImage;
import com.shopmcp.product.exception.ImageLimitReachedException;
import com.shopmcp.product.exception.ImageNotFoundException;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.mapper.ProductImageMapper;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.util.Ids;
import com.shopmcp.product.validation.ProductConstraints;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ProductImageService {

    private static final Logger log = LoggerFactory.getLogger(ProductImageService.class);
    private static final String ALT_TEXT_FIELD = "altText";
    private static final String ALT_TEXT_TOO_LONG = "size must be between 0 and " + ProductConstraints.ALT_TEXT_MAX;
    private static final String ADD_MESSAGE = "product-service: add image %s for product %s";
    private static final String DELETE_MESSAGE = "product-service: delete image %s of product %s";
    private static final String PATH_FORMAT = "%s/%s/%s/%s.%s";

    private final VendorContextService vendorContextService;
    private final ImageValidator imageValidator;
    private final ProductRepository productRepository;
    private final ImageStorageClient imageStorageClient;
    private final TimeSource timeSource;
    private final int maxImages;
    private final String pathPrefix;

    public ProductImageService(VendorContextService vendorContextService, ImageValidator imageValidator,
                               ProductRepository productRepository, ImageStorageClient imageStorageClient,
                               TimeSource timeSource, ProductProperties productProperties,
                               GithubStorageProperties storageProperties) {
        this.vendorContextService = vendorContextService;
        this.imageValidator = imageValidator;
        this.productRepository = productRepository;
        this.imageStorageClient = imageStorageClient;
        this.timeSource = timeSource;
        this.maxImages = productProperties.images().maxPerProduct();
        this.pathPrefix = storageProperties.pathPrefix();
    }

    public Mono<ProductImageResponse> upload(CurrentUser user, String productId, ImageUploadCommand command) {
        return Mono.defer(() -> {
            String altText = normalizeAltText(command.altText());
            return vendorContextService.requireApprovedVendor(user)
                    .flatMap(vendor -> ownedProduct(productId, vendor.id())
                            .flatMap(this::requireRoom)
                            .flatMap(product -> imageValidator.readAndValidate(command.content()))
                            .flatMap(image -> storeAndAttach(productId, vendor.id(), image, altText)));
        });
    }

    public Mono<Void> delete(CurrentUser user, String productId, String imageId) {
        return vendorContextService.requireApprovedVendor(user)
                .flatMap(vendor -> ownedProduct(productId, vendor.id())
                        .flatMap(product -> Mono.justOrEmpty(product.image(imageId))
                                .switchIfEmpty(Mono.error(() -> new ImageNotFoundException(imageId)))
                                .flatMap(image -> imageStorageClient.delete(image.githubPath(), image.githubSha(),
                                                DELETE_MESSAGE.formatted(imageId, productId))
                                        .then(Mono.defer(() -> productRepository.update(productId,
                                                current -> detach(Ownership.requireOwned(current, vendor.id()),
                                                        imageId))))
                                        .doOnError(error -> log.atError()
                                                .setMessage("Image file deleted but row removal failed")
                                                .addKeyValue("productId", productId)
                                                .addKeyValue("imageId", imageId)
                                                .setCause(error)
                                                .log()))))
                .then();
    }

    public Mono<ProductImageResponse> setPrimary(CurrentUser user, String productId, String imageId) {
        return vendorContextService.requireApprovedVendor(user)
                .flatMap(vendor -> ownedProduct(productId, vendor.id())
                        .flatMap(product -> Mono.justOrEmpty(product.image(imageId))
                                .switchIfEmpty(Mono.error(() -> new ImageNotFoundException(imageId)))
                                .flatMap(image -> image.primary()
                                        ? Mono.just(image)
                                        : productRepository.update(productId, current -> markPrimary(
                                                        Ownership.requireOwned(current, vendor.id()), imageId))
                                                .flatMap(updated -> Mono.justOrEmpty(updated.image(imageId)))
                                                .switchIfEmpty(Mono.error(() -> new ImageNotFoundException(imageId))))))
                .map(ProductImageMapper::toResponse);
    }

    private Mono<ProductImageResponse> storeAndAttach(String productId, String vendorId, ValidatedImage image,
                                                      String altText) {
        String imageId = Ids.newId();
        String path = PATH_FORMAT.formatted(pathPrefix, vendorId, productId, imageId, image.type().extension());
        StoreImageCommand command = new StoreImageCommand(path, image.bytes(), ADD_MESSAGE.formatted(imageId,
                productId));
        return imageStorageClient.store(command)
                .flatMap(stored -> productRepository.update(productId, current -> attach(
                                Ownership.requireOwned(current, vendorId), newImage(imageId, stored, image, altText)))
                        .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                        .flatMap(updated -> Mono.justOrEmpty(updated.image(imageId)))
                        .onErrorResume(error -> discardStored(stored, imageId, productId).then(Mono.error(error))))
                .map(ProductImageMapper::toResponse);
    }

    private ProductImage newImage(String imageId, StoredImage stored, ValidatedImage image, String altText) {
        Instant now = timeSource.now();
        return new ProductImage(imageId, stored.path(), stored.sha(), stored.url(), image.type().contentType(),
                image.size(), altText, false, 0, now, now);
    }

    private Product attach(Product product, ProductImage image) {
        if (product.images().size() >= maxImages) {
            throw new ImageLimitReachedException(maxImages);
        }
        int displayOrder = product.images().stream()
                .mapToInt(ProductImage::displayOrder)
                .map(order -> order + 1)
                .max()
                .orElse(0);
        ProductImage placed = new ProductImage(image.id(), image.githubPath(), image.githubSha(), image.url(),
                image.contentType(), image.sizeBytes(), image.altText(), product.primaryImage().isEmpty(),
                displayOrder, image.createdAt(), image.updatedAt());
        return product.withImages(Stream.concat(product.images().stream(), Stream.of(placed)).toList());
    }

    private Product detach(Product product, String imageId) {
        List<ProductImage> remaining = new ArrayList<>(product.images().stream()
                .filter(image -> !image.id().equals(imageId))
                .toList());
        boolean hasPrimary = remaining.stream().anyMatch(ProductImage::primary);
        if (!hasPrimary && !remaining.isEmpty()) {
            remaining.set(0, remaining.getFirst().withPrimary(true, timeSource.now()));
        }
        return product.withImages(remaining);
    }

    private Product markPrimary(Product product, String imageId) {
        if (product.image(imageId).isEmpty()) {
            throw new ImageNotFoundException(imageId);
        }
        Instant now = timeSource.now();
        return product.withImages(product.images().stream()
                .map(image -> image.withPrimary(image.id().equals(imageId), now))
                .toList());
    }

    private Mono<Product> requireRoom(Product product) {
        if (product.images().size() >= maxImages) {
            return Mono.error(new ImageLimitReachedException(maxImages));
        }
        return Mono.just(product);
    }

    private Mono<Void> discardStored(StoredImage stored, String imageId, String productId) {
        return imageStorageClient.delete(stored.path(), stored.sha(), DELETE_MESSAGE.formatted(imageId, productId))
                .onErrorResume(error -> {
                    log.atError().setMessage("Orphan image file left in storage")
                            .addKeyValue("path", stored.path())
                            .log();
                    return Mono.empty();
                });
    }

    private Mono<Product> ownedProduct(String productId, String vendorId) {
        return productRepository.findByIdAndVendorId(productId, vendorId)
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)));
    }

    private static String normalizeAltText(String altText) {
        String normalized = Texts.trimToNull(altText);
        if (normalized != null && normalized.length() > ProductConstraints.ALT_TEXT_MAX) {
            throw new ValidationException(ALT_TEXT_FIELD, ALT_TEXT_TOO_LONG, altText);
        }
        return normalized;
    }
}
