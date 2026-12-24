package com.shopmcp.product.service;

import com.shopmcp.product.client.InventoryClient;
import com.shopmcp.product.client.dto.CreateInventoryRequestDto;
import com.shopmcp.product.client.dto.InventoryDto;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.dto.request.CreateProductRequest;
import com.shopmcp.product.dto.request.ProductAttributeRequest;
import com.shopmcp.product.dto.request.UpdateProductRequest;
import com.shopmcp.product.dto.request.UpdateProductStatusRequest;
import com.shopmcp.product.dto.response.ManagedProductResponse;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductAttribute;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.ErrorCode;
import com.shopmcp.product.exception.ProductDeactivatedByAdminException;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ShopException;
import com.shopmcp.product.exception.SkuAlreadyExistsException;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.UniqueConstraintViolationException;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.security.Permission;
import com.shopmcp.product.util.Ids;
import com.shopmcp.product.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ProductManagementService {

    private static final Logger log = LoggerFactory.getLogger(ProductManagementService.class);
    private static final String STATUS_CHANGE_DENIED = "Changing a product's status needs products:moderate or "
            + StorePermission.STORE_MANAGE + ".";

    private final VendorContextService vendorContextService;
    private final ProductModerationService productModerationService;
    private final CategoryService categoryService;
    private final ProductRepository productRepository;
    private final InventoryClient inventoryClient;
    private final SlugGenerator slugGenerator;
    private final TimeSource timeSource;
    private final ProductProperties properties;

    public ProductManagementService(VendorContextService vendorContextService,
                                    ProductModerationService productModerationService,
                                    CategoryService categoryService, ProductRepository productRepository,
                                    InventoryClient inventoryClient, SlugGenerator slugGenerator,
                                    TimeSource timeSource, ProductProperties properties) {
        this.vendorContextService = vendorContextService;
        this.productModerationService = productModerationService;
        this.categoryService = categoryService;
        this.productRepository = productRepository;
        this.inventoryClient = inventoryClient;
        this.slugGenerator = slugGenerator;
        this.timeSource = timeSource;
        this.properties = properties;
    }

    public Mono<ManagedProductResponse> create(CurrentUser user, CreateProductRequest request) {
        String sku = normalizeSku(request.sku());
        return vendorContextService.requireApprovedVendor(user)
                .flatMap(vendor -> categoryService.requireActiveLeaf(request.categoryId())
                        .flatMap(category -> productRepository.existsByVendorIdAndSku(vendor.id(), sku)
                                .flatMap(exists -> exists
                                        ? Mono.error(new SkuAlreadyExistsException(sku))
                                        : productRepository.create(newProduct(request, vendor.id(), sku)))
                                .onErrorMap(error -> error instanceof UniqueConstraintViolationException violation
                                                && violation.violates(ProductRepository.SKU_CONSTRAINT),
                                        error -> new SkuAlreadyExistsException(sku))
                                .flatMap(product -> createInventory(product, request)
                                        .map(inventory -> ProductMapper.toManaged(product, category, inventory)))));
    }

    public Mono<ManagedProductResponse> update(CurrentUser user, String productId, UpdateProductRequest request) {
        Product.EditableFields fields = editableFields(request);
        return vendorContextService.requireApprovedVendor(user)
                .flatMap(vendor -> ownedProduct(productId, vendor.id())
                        .flatMap(existing -> categoryFor(existing, request.categoryId()))
                        .flatMap(category -> productRepository.update(productId,
                                        current -> Ownership.requireOwned(current, vendor.id())
                                                .withEditableFields(fields, timeSource.now()))
                                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                                .map(updated -> ProductMapper.toManaged(updated, category.orElse(null), null))));
    }

    public Mono<ManagedProductResponse> changeStatus(CurrentUser user, String productId,
                                                     UpdateProductStatusRequest request) {
        if (user.hasPermission(Permission.PRODUCTS_MODERATE)) {
            return productModerationService.changeStatus(user, productId, request);
        }
        if (user.permissions().contains(StorePermission.STORE_MANAGE)) {
            return changeOwnStatus(user, productId, request);
        }
        return Mono.error(() -> new ShopException(ErrorCode.FORBIDDEN, STATUS_CHANGE_DENIED));
    }

    private Mono<ManagedProductResponse> changeOwnStatus(CurrentUser user, String productId,
                                                         UpdateProductStatusRequest request) {
        return vendorContextService.requireApprovedVendor(user)
                .flatMap(vendor -> ownedProduct(productId, vendor.id())
                        .flatMap(existing -> existing.status() == request.status()
                                ? Mono.just(existing)
                                : productRepository.update(productId,
                                                current -> withOwnerStatus(Ownership.requireOwned(current, vendor.id()),
                                                        request.status()))
                                        .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                                        .doOnNext(updated -> logStatusChange(existing.status(), updated, user,
                                                request.reason()))))
                .flatMap(product -> optionalCategory(product.categoryId())
                        .map(category -> ProductMapper.toManaged(product, category.orElse(null), null)));
    }

    private Product withOwnerStatus(Product product, ProductStatus requested) {
        if (product.deactivatedByAdmin() && requested == ProductStatus.ACTIVE) {
            throw new ProductDeactivatedByAdminException();
        }
        return product.withStatus(requested, timeSource.now());
    }

    private Mono<InventoryDto> createInventory(Product product, CreateProductRequest request) {
        int threshold = Objects.requireNonNullElse(request.lowStockThreshold(),
                properties.defaultLowStockThreshold());
        CreateInventoryRequestDto inventoryRequest = new CreateInventoryRequestDto(product.id(), product.vendorId(),
                request.initialStock(), threshold);
        return inventoryClient.createInventory(inventoryRequest)
                .onErrorResume(error -> compensate(product).then(Mono.error(error)));
    }

    private Mono<Void> compensate(Product product) {
        return productRepository.delete(product)
                .doOnSuccess(ignored -> log.atWarn().setMessage("Product creation compensated")
                        .addKeyValue("productId", product.id())
                        .log())
                .onErrorResume(error -> {
                    log.atError().setMessage("Orphan product without inventory")
                            .addKeyValue("productId", product.id())
                            .setCause(error)
                            .log();
                    return Mono.empty();
                });
    }

    private Mono<Product> ownedProduct(String productId, String vendorId) {
        return productRepository.findByIdAndVendorId(productId, vendorId)
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)));
    }

    private Mono<Optional<Category>> categoryFor(Product existing, String categoryId) {
        if (existing.categoryId().equals(categoryId)) {
            return optionalCategory(categoryId);
        }
        return categoryService.requireActiveLeaf(categoryId).map(Optional::of);
    }

    private Mono<Optional<Category>> optionalCategory(String categoryId) {
        return categoryService.findById(categoryId).map(Optional::of).defaultIfEmpty(Optional.empty());
    }

    private Product newProduct(CreateProductRequest request, String vendorId, String sku) {
        String productId = Ids.newId();
        Instant now = timeSource.now();
        String name = request.name().trim();
        BigDecimal price = Money.normalize(request.price());
        return new Product(productId, vendorId, request.categoryId(), sku, name,
                slugGenerator.productSlug(name, productId), Texts.trimToNull(request.description()),
                Texts.trimToNull(request.brand()), price, mrpOrPrice(request.mrp(), price), Money.CURRENCY,
                ProductStatus.ACTIVE, true, false, attributes(request.attributes()), List.of(), 0L, now, now,
                ProductRating.NONE);
    }

    private static Product.EditableFields editableFields(UpdateProductRequest request) {
        BigDecimal price = Money.normalize(request.price());
        return new Product.EditableFields(request.name().trim(), Texts.trimToNull(request.description()),
                Texts.trimToNull(request.brand()), price, mrpOrPrice(request.mrp(), price), request.categoryId(),
                attributes(request.attributes()));
    }

    private static BigDecimal mrpOrPrice(BigDecimal mrp, BigDecimal price) {
        return mrp == null ? price : Money.normalize(mrp);
    }

    private static List<ProductAttribute> attributes(List<ProductAttributeRequest> requests) {
        if (requests == null) {
            return List.of();
        }
        return requests.stream()
                .map(attribute -> new ProductAttribute(attribute.name().trim(), attribute.value().trim()))
                .toList();
    }

    private static String normalizeSku(String sku) {
        return sku.trim().toUpperCase(Locale.ROOT);
    }

    private static void logStatusChange(ProductStatus from, Product updated, CurrentUser user, String reason) {
        log.atInfo().setMessage("Product status changed")
                .addKeyValue("productId", updated.id())
                .addKeyValue("from", from)
                .addKeyValue("to", updated.status())
                .addKeyValue("userId", user.userId())
                .addKeyValue("reason", reason)
                .log();
    }
}
