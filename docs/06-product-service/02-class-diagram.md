# 06.2 — Product Service: Class Diagram

Layered structure (`controller → service → repository / client`). Controllers never touch repositories or clients, and services never return entities to controllers. The diagram is split into five views so each stays readable. Generic types are written with `~` (Mermaid syntax): `Mono~ProductDetailResponse~` means `Mono<ProductDetailResponse>`. Mermaid cannot render generics with a comma, so repository supertypes are shown without type arguments (they are all `ReactiveCrudRepository<Entity, String>`).

## 1. Layered class diagrams

### 1.1 Controllers → services

```mermaid
classDiagram
    direction LR

    class CategoryController {
        <<RestController /api/v1/categories>>
        -CategoryService categoryService
        +listTree() Flux~CategoryResponse~
        +getById(String categoryId) Mono~CategoryResponse~
    }
    class ProductController {
        <<RestController /api/v1/products>>
        -ProductQueryService productQueryService
        +search(ProductSearchCriteria criteria) Mono~PageResponse~ProductSummaryResponse~~
        +getById(String productId) Mono~ProductDetailResponse~
    }
    class VendorProductController {
        <<RestController /api/v1/vendor/products>>
        -VendorProductService vendorProductService
        -CurrentUserResolver currentUser
        +list(VendorProductSearchCriteria criteria) Mono~PageResponse~ManagedProductSummaryResponse~~
        +create(CreateProductRequest request) Mono~ResponseEntity~ManagedProductResponse~~
        +update(String productId, UpdateProductRequest request) Mono~ManagedProductResponse~
        +changeStatus(String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    class VendorProductImageController {
        <<RestController /api/v1/vendor/products/id/images>>
        -ProductImageService productImageService
        -CurrentUserResolver currentUser
        +upload(String productId, Mono~FilePart~ file, String altText) Mono~ResponseEntity~ProductImageResponse~~
        +delete(String productId, String imageId) Mono~ResponseEntity~Void~~
        +setPrimary(String productId, String imageId) Mono~ProductImageResponse~
    }
    class AdminCategoryController {
        <<RestController /api/v1/admin/categories>>
        -CategoryService categoryService
        +create(CreateCategoryRequest request) Mono~ResponseEntity~CategoryResponse~~
        +update(String categoryId, UpdateCategoryRequest request) Mono~CategoryResponse~
        +delete(String categoryId) Mono~ResponseEntity~Void~~
    }
    note for AdminCategoryController "PreAuthorize hasAuthority categories:manage\non create, update, delete"
    class AdminProductController {
        <<RestController /api/v1/admin/products>>
        -AdminProductService adminProductService
        -CurrentUserResolver currentUser
        +search(AdminProductSearchCriteria criteria) Mono~PageResponse~ManagedProductSummaryResponse~~
        +changeStatus(String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    note for AdminProductController "PreAuthorize hasAuthority:\nsearch = products:read\nchangeStatus = products:moderate"
    class InternalProductController {
        <<RestController /internal/v1/products>>
        -InternalProductService internalProductService
        +batch(ProductBatchRequest request) Flux~ProductSnapshotResponse~
        +updateVisibility(String vendorId, UpdateVendorVisibilityRequest request) Mono~VisibilityUpdateResponse~
    }

    class CategoryService {
        +findActiveTree() Flux~CategoryResponse~
        +findActiveById(String id) Mono~CategoryResponse~
        +create(CreateCategoryRequest request) Mono~CategoryResponse~
        +update(String id, UpdateCategoryRequest request) Mono~CategoryResponse~
        +delete(String id) Mono~Void~
        +requireActiveLeaf(String id) Mono~Category~
        +resolveSubtreeIds(String id) Mono~List~String~~
        +breadcrumb(Category category) Mono~List~CategoryRefResponse~~
    }
    class ProductQueryService {
        +search(ProductSearchCriteria criteria) Mono~PageResponse~ProductSummaryResponse~~
        +findVisibleById(String productId) Mono~ProductDetailResponse~
    }
    class VendorProductService {
        +list(CurrentUser user, VendorProductSearchCriteria criteria) Mono~PageResponse~ManagedProductSummaryResponse~~
        +create(CurrentUser user, CreateProductRequest request) Mono~ManagedProductResponse~
        +update(CurrentUser user, String productId, UpdateProductRequest request) Mono~ManagedProductResponse~
        +changeStatus(CurrentUser user, String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    class ProductImageService {
        +upload(CurrentUser user, String productId, FilePart file, String altText) Mono~ProductImageResponse~
        +delete(CurrentUser user, String productId, String imageId) Mono~Void~
        +setPrimary(CurrentUser user, String productId, String imageId) Mono~ProductImageResponse~
    }
    class AdminProductService {
        +search(AdminProductSearchCriteria criteria) Mono~PageResponse~ManagedProductSummaryResponse~~
        +changeStatus(CurrentUser admin, String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    class InternalProductService {
        +findSnapshots(ProductBatchRequest request) Flux~ProductSnapshotResponse~
        +updateVendorVisibility(String vendorId, boolean vendorActive) Mono~VisibilityUpdateResponse~
    }

    CategoryController --> CategoryService
    AdminCategoryController --> CategoryService
    ProductController --> ProductQueryService
    VendorProductController --> VendorProductService
    VendorProductImageController --> ProductImageService
    AdminProductController --> AdminProductService
    InternalProductController --> InternalProductService
```

> **Method security on admin controllers** (permission-based, see [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list)):
>
> | Controller method | Annotation |
> |---|---|
> | `AdminCategoryController.create` / `update` / `delete` | `@PreAuthorize("hasAuthority('categories:manage')")` |
> | `AdminProductController.search` | `@PreAuthorize("hasAuthority('products:read')")` |
> | `AdminProductController.changeStatus` | `@PreAuthorize("hasAuthority('products:moderate')")` |
>
> Vendor controllers keep `@PreAuthorize("hasRole('VENDOR')")`. `SecurityConfig` keeps `/api/v1/admin/**` at `.authenticated()` (the gateway already requires `ROLE_ADMIN` or at least one permission); the annotation is the source of truth.

### 1.2 Services → repositories and clients

```mermaid
classDiagram
    direction LR

    class ProductQueryService
    class VendorProductService
    class ProductImageService
    class AdminProductService
    class InternalProductService
    class CategoryService

    class VendorContextService {
        -VendorClient vendorClient
        -AsyncCache vendorCache
        +requireApprovedVendor(CurrentUser user) Mono~VendorSummaryDto~
    }
    class ImageValidator {
        +readAndValidate(FilePart file) Mono~ValidatedImage~
        +detectType(byte[] head) Optional~ImageType~
    }
    class SlugGenerator {
        +categorySlug(String name) String
        +productSlug(String name, String productId) String
    }

    class CategoryRepository {
        <<ReactiveCrudRepository>>
        +findAllByActiveTrueOrderByDisplayOrderAscNameAsc() Flux~Category~
        +findByIdAndActiveTrue(String id) Mono~Category~
        +findAllByParentIdOrderByDisplayOrderAscNameAsc(String parentId) Flux~Category~
        +existsByParentId(String parentId) Mono~Boolean~
        +existsBySlug(String slug) Mono~Boolean~
        +existsBySlugAndIdNot(String slug, String id) Mono~Boolean~
    }
    class ProductRepository {
        <<ReactiveCrudRepository>>
        +findByIdAndVendorId(String id, String vendorId) Mono~Product~
        +findByIdAndStatusAndVendorActiveTrue(String id, ProductStatus status) Mono~Product~
        +findAllByIdIn(Collection ids) Flux~Product~
        +existsByVendorIdAndSku(String vendorId, String sku) Mono~Boolean~
        +existsByCategoryId(String categoryId) Mono~Boolean~
        +lockById(String id) Mono~String~
        +updateVendorActive(String vendorId, boolean active) Mono~Long~
    }
    class ProductQueryRepository {
        <<Repository R2dbcEntityTemplate>>
        +search(ProductFilter filter, Pageable pageable) Flux~Product~
        +count(ProductFilter filter) Mono~Long~
    }
    class ProductImageRepository {
        <<ReactiveCrudRepository>>
        +findAllByProductIdOrderByDisplayOrderAsc(String productId) Flux~ProductImage~
        +findPrimaryByProductIdIn(Collection productIds) Flux~ProductImage~
        +findByIdAndProductId(String id, String productId) Mono~ProductImage~
        +findFirstByProductIdOrderByDisplayOrderAsc(String productId) Mono~ProductImage~
        +countByProductId(String productId) Mono~Long~
        +findMaxDisplayOrder(String productId) Mono~Integer~
        +clearPrimary(String productId) Mono~Integer~
        +markPrimary(String imageId) Mono~Integer~
    }
    class ProductAttributeRepository {
        <<ReactiveCrudRepository>>
        +findAllByProductIdOrderByNameAsc(String productId) Flux~ProductAttribute~
        +findAllByProductIdIn(Collection productIds) Flux~ProductAttribute~
        +deleteAllByProductId(String productId) Mono~Long~
    }

    class VendorClient {
        +findByUserId(String userId) Mono~VendorSummaryDto~
        +findByIds(Collection vendorIds) Flux~VendorSummaryDto~
    }
    class InventoryClient {
        +createInventory(CreateInventoryRequestDto request) Mono~InventoryDto~
        +findAvailability(Collection productIds) Flux~AvailabilityDto~
    }
    class ImageStorageClient {
        <<interface>>
        +store(StoreImageCommand command) Mono~StoredImage~
        +delete(String path, String sha, String commitMessage) Mono~Void~
    }

    CategoryService --> CategoryRepository
    CategoryService --> ProductRepository
    CategoryService --> SlugGenerator

    ProductQueryService --> ProductQueryRepository
    ProductQueryService --> ProductRepository
    ProductQueryService --> ProductImageRepository
    ProductQueryService --> ProductAttributeRepository
    ProductQueryService --> CategoryService
    ProductQueryService --> VendorClient
    ProductQueryService --> InventoryClient

    VendorProductService --> VendorContextService
    VendorProductService --> CategoryService
    VendorProductService --> ProductRepository
    VendorProductService --> ProductQueryRepository
    VendorProductService --> ProductAttributeRepository
    VendorProductService --> ProductImageRepository
    VendorProductService --> InventoryClient
    VendorProductService --> SlugGenerator

    ProductImageService --> VendorContextService
    ProductImageService --> ImageValidator
    ProductImageService --> ProductRepository
    ProductImageService --> ProductImageRepository
    ProductImageService --> ImageStorageClient

    AdminProductService --> ProductQueryRepository
    AdminProductService --> ProductRepository
    AdminProductService --> VendorClient

    InternalProductService --> ProductRepository
    InternalProductService --> ProductImageRepository

    VendorContextService --> VendorClient
```

### 1.3 Image storage abstraction

```mermaid
classDiagram
    direction LR

    class ImageStorageClient {
        <<interface>>
        +store(StoreImageCommand command) Mono~StoredImage~
        +delete(String path, String sha, String commitMessage) Mono~Void~
    }
    class GithubImageStorageClient {
        <<Component>>
        -WebClient githubWebClient
        -GithubStorageProperties props
        +store(StoreImageCommand command) Mono~StoredImage~
        +delete(String path, String sha, String commitMessage) Mono~Void~
        -contentsUri(String path) URI
        -rawUrl(String path) String
        -isConflict(Throwable error) boolean
        -toStorageException(Throwable error) ImageStorageException
    }
    class S3ImageStorageClient {
        <<future>>
    }
    class CloudinaryImageStorageClient {
        <<future>>
    }
    class GithubStorageProperties {
        <<record ConfigurationProperties shopmcp.github>>
        +String apiBaseUrl
        +String rawBaseUrl
        +String token
        +String owner
        +String repo
        +String branch
        +String pathPrefix
        +Duration timeout
        +Duration conflictRetryBackoff
    }
    class StoreImageCommand {
        <<record>>
        +String path
        +byte[] content
        +String commitMessage
    }
    class StoredImage {
        <<record>>
        +String path
        +String sha
        +String url
    }
    class GithubPutContentRequest {
        <<record>>
        +String message
        +String content
        +String branch
    }
    class GithubDeleteContentRequest {
        <<record>>
        +String message
        +String sha
        +String branch
    }
    class GithubContentResponse {
        <<record>>
        +Content content
        +Commit commit
    }

    ImageStorageClient <|.. GithubImageStorageClient
    ImageStorageClient <|.. S3ImageStorageClient
    ImageStorageClient <|.. CloudinaryImageStorageClient
    GithubImageStorageClient --> GithubStorageProperties
    GithubImageStorageClient ..> GithubPutContentRequest : sends
    GithubImageStorageClient ..> GithubDeleteContentRequest : sends
    GithubImageStorageClient ..> GithubContentResponse : receives
    ImageStorageClient ..> StoreImageCommand
    ImageStorageClient ..> StoredImage
```

> Swapping storage later = add `S3ImageStorageClient` and switch the active bean (for example `@ConditionalOnProperty("shopmcp.image-storage.provider")`). `ProductImageService` and the `product_images` table do not change: `github_path` / `github_sha` become "storage key" / "version tag" in spirit, and a migration can rename them.

### 1.4 Entities and enums

```mermaid
classDiagram
    direction LR

    class Persistable {
        <<interface>>
        +getId() String
        +isNew() boolean
    }
    class BaseEntity {
        <<abstract>>
        -String id
        -Instant createdAt
        -Instant updatedAt
        -boolean isNew
        #markNew() void
    }
    class Category {
        -String parentId
        -String name
        -String slug
        -String description
        -int displayOrder
        -boolean active
        +isTopLevel() boolean
    }
    class Product {
        -String vendorId
        -String categoryId
        -String sku
        -String name
        -String slug
        -String description
        -String brand
        -BigDecimal price
        -BigDecimal mrp
        -String currency
        -ProductStatus status
        -boolean vendorActive
        -Long version
        +isPubliclyVisible() boolean
    }
    class ProductImage {
        -String productId
        -String githubPath
        -String githubSha
        -String url
        -String contentType
        -int sizeBytes
        -String altText
        -boolean primary
        -int displayOrder
    }
    class ProductAttribute {
        -String productId
        -String name
        -String value
    }
    class ProductStatus {
        <<enumeration>>
        ACTIVE
        INACTIVE
    }
    class ImageType {
        <<enumeration>>
        JPEG
        PNG
        WEBP
        +extension() String
        +contentType() String
    }

    Persistable <|.. BaseEntity
    BaseEntity <|-- Category
    BaseEntity <|-- Product
    BaseEntity <|-- ProductImage
    BaseEntity <|-- ProductAttribute
    Category "1" --> "0..*" Category : children
    Category "1" --> "0..*" Product : classifies
    Product "1" --> "0..8" ProductImage : images
    Product "1" --> "0..20" ProductAttribute : attributes
    Product --> ProductStatus
```

> The arrows show **foreign-key IDs**, not object references. R2DBC has no relationships: services load children with separate queries and assemble responses in mappers.

### 1.5 Exceptions

```mermaid
classDiagram
    direction TB

    class ShopException {
        <<shopmcp-common>>
        -String code
        -HttpStatus status
        +ShopException(String code, HttpStatus status, String message)
    }
    class DownstreamUnavailableException {
        <<shopmcp-common 503>>
    }
    class DownstreamTimeoutException {
        <<shopmcp-common 504>>
    }
    class ProductNotFoundException {
        <<404>>
    }
    class CategoryNotFoundException {
        <<404>>
    }
    class CategoryAlreadyExistsException {
        <<409>>
    }
    class CategoryNotEmptyException {
        <<409>>
    }
    class CategoryDepthExceededException {
        <<400>>
    }
    class CategoryNotLeafException {
        <<400 VALIDATION_FAILED>>
    }
    class SkuAlreadyExistsException {
        <<409>>
    }
    class VendorNotActiveException {
        <<403>>
    }
    class InvalidImageException {
        <<400>>
    }
    class ImageTooLargeException {
        <<413>>
    }
    class ImageLimitReachedException {
        <<409>>
    }
    class ImageNotFoundException {
        <<404>>
    }
    class ImageStorageException {
        <<502>>
    }

    ShopException <|-- DownstreamUnavailableException
    ShopException <|-- DownstreamTimeoutException
    ShopException <|-- ProductNotFoundException
    ShopException <|-- CategoryNotFoundException
    ShopException <|-- CategoryAlreadyExistsException
    ShopException <|-- CategoryNotEmptyException
    ShopException <|-- CategoryDepthExceededException
    ShopException <|-- CategoryNotLeafException
    ShopException <|-- SkuAlreadyExistsException
    ShopException <|-- VendorNotActiveException
    ShopException <|-- InvalidImageException
    ShopException <|-- ImageTooLargeException
    ShopException <|-- ImageLimitReachedException
    ShopException <|-- ImageNotFoundException
    ShopException <|-- ImageStorageException
```

## 2. DTO catalog

All DTOs are Java **records**. Request DTOs never contain `id`, `vendorId`, `status` (except the status-change DTO), `vendorActive`, `currency`, `slug` (products), `createdAt`, or `version`. This blocks mass assignment. Responses omit `null` fields (`non_null`) **except** the availability fields marked `@JsonInclude(ALWAYS)`, which must show an explicit `null` when inventory is degraded.

### 2.1 Request DTOs (`dto/request`)

```java
// ---------- Products ----------
@ValidPricing                                   // class-level: mrp == null || mrp >= price → error on field "mrp"
public record CreateProductRequest(
    @NotBlank @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9_-]{1,63}$") String sku,
    @NotBlank @Size(min = 2, max = 200) String name,
    @Size(max = 5000) String description,
    @Size(max = 100) String brand,
    @NotNull @DecimalMin("1.00") @DecimalMax("9999999.99") @Digits(integer = 7, fraction = 2) BigDecimal price,
    @DecimalMin("1.00") @DecimalMax("9999999.99") @Digits(integer = 7, fraction = 2) BigDecimal mrp,   // null → price
    @NotBlank @UUID String categoryId,
    @NotNull @Min(0) @Max(100_000) Integer initialStock,
    @Min(0) @Max(10_000) Integer lowStockThreshold,                                                  // null → 5
    @Size(max = 20) @UniqueAttributeNames List<@Valid @NotNull ProductAttributeRequest> attributes  // null → []
) {}

@ValidPricing
public record UpdateProductRequest(                       // PUT = full replacement of editable fields
    @NotBlank @Size(min = 2, max = 200) String name,
    @Size(max = 5000) String description,                 // null clears it
    @Size(max = 100) String brand,                        // null clears it
    @NotNull @DecimalMin("1.00") @DecimalMax("9999999.99") @Digits(integer = 7, fraction = 2) BigDecimal price,
    @DecimalMin("1.00") @DecimalMax("9999999.99") @Digits(integer = 7, fraction = 2) BigDecimal mrp,
    @NotBlank @UUID String categoryId,
    @NotNull @Size(max = 20) @UniqueAttributeNames List<@Valid @NotNull ProductAttributeRequest> attributes  // [] removes all
) {}

public record ProductAttributeRequest(
    @NotBlank @Size(max = 50) String name,
    @NotBlank @Size(max = 100) String value
) {}

public record UpdateProductStatusRequest(                 // vendor and admin
    @NotNull ProductStatus status,
    @Size(max = 500) String reason                        // optional, logged for audit only
) {}

// ---------- Categories ----------
public record CreateCategoryRequest(
    @NotBlank @Size(max = 100) String name,
    @Size(max = 120) @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$") String slug,   // null → generated from name
    @Size(max = 500) String description,
    @UUID String parentId,                                // null → top-level
    @Min(0) @Max(9999) Integer displayOrder,              // null → 0
    Boolean active                                        // null → true
) {}

public record UpdateCategoryRequest(                      // PUT = full replacement
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 120) @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$") String slug,
    @Size(max = 500) String description,
    @UUID String parentId,
    @NotNull @Min(0) @Max(9999) Integer displayOrder,
    @NotNull Boolean active
) {}

// ---------- Query parameter records (bound with @Valid @ModelAttribute) ----------
@ValidPriceRange                                          // minPrice <= maxPrice when both present
public record ProductSearchCriteria(
    @Size(min = 2, max = 100) String q,
    @UUID String categoryId,
    @UUID String vendorId,
    @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal minPrice,
    @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal maxPrice,
    @Min(0) Integer page,                                 // null → 0
    @Min(1) @Max(100) Integer size,                       // null → 20
    @Pattern(regexp = "^(price|createdAt|name)(,(asc|desc))?$") String sort   // null → "createdAt,desc"
) {}

public record VendorProductSearchCriteria(
    @Size(min = 2, max = 100) String q,                   // name or SKU
    ProductStatus status,
    @UUID String categoryId,
    @Min(0) Integer page,
    @Min(1) @Max(100) Integer size,
    @Pattern(regexp = "^(createdAt|updatedAt|name|price)(,(asc|desc))?$") String sort
) {}

public record AdminProductSearchCriteria(
    @Size(min = 2, max = 100) String q,                   // name, brand or SKU
    ProductStatus status,
    @UUID String vendorId,
    @UUID String categoryId,
    @Min(0) Integer page,
    @Min(1) @Max(100) Integer size,
    @Pattern(regexp = "^(createdAt|updatedAt|name|price)(,(asc|desc))?$") String sort
) {}

// ---------- Internal ----------
public record ProductBatchRequest(
    @NotEmpty @Size(max = 100) List<@NotBlank @UUID String> productIds
) {}

public record UpdateVendorVisibilityRequest(
    @NotNull Boolean vendorActive
) {}
```

**Custom constraints** (in `dto/request/validation`): `@ValidPricing` (class-level, reports field `mrp`, message "must be greater than or equal to price"), `@ValidPriceRange` (class-level, reports field `maxPrice`), `@UniqueAttributeNames` (case-insensitive, trimmed). `@UUID` is `org.hibernate.validator.constraints.UUID`.

**Multipart upload** has no record. The controller takes `@RequestPart("file") Mono<FilePart> file` and `@RequestPart(name = "altText", required = false) String altText`. `altText` is checked in the service: maximum 255 characters, trimmed, blank → `null`, otherwise `400 VALIDATION_FAILED` on field `altText`.

### 2.2 Response DTOs (`dto/response`)

| Record | Fields | Used by |
|---|---|---|
| `ProductSummaryResponse` | `id, name, slug, brand, price, mrp, currency, discountPercent (Integer), primaryImageUrl, category (CategoryRefResponse), vendor (VendorRefResponse), inStock (Boolean, @JsonInclude(ALWAYS))` | Public search |
| `ProductDetailResponse` | `id, sku, name, slug, description, brand, price, mrp, currency, discountPercent, category (CategoryRefResponse), breadcrumb (List<CategoryRefResponse>), vendor (VendorRefResponse), images (List<ProductImageResponse>), attributes (List<ProductAttributeResponse>), availability (AvailabilityResponse), createdAt, updatedAt` | Public detail |
| `ManagedProductSummaryResponse` | `id, vendorId, vendor (VendorRefResponse, admin list only), sku, name, slug, brand, price, mrp, currency, status, vendorActive, category (CategoryRefResponse), primaryImageUrl, createdAt, updatedAt` | Vendor list, admin list |
| `ManagedProductResponse` | `id, vendorId, sku, name, slug, description, brand, price, mrp, currency, status, vendorActive, category (CategoryRefResponse), images, attributes, inventory (InventoryInfoResponse, create only), version, createdAt, updatedAt` | Vendor create, update, status; admin status |
| `ProductImageResponse` | `id, url, contentType, sizeBytes, altText, primary, displayOrder, createdAt` | Detail, upload, set primary |
| `ProductAttributeResponse` | `name, value` | Detail, managed product |
| `CategoryResponse` | `id, parentId, name, slug, description, displayOrder, active, children (List<CategoryResponse>), breadcrumb (List<CategoryRefResponse>, single-category GET only), createdAt, updatedAt` | Categories (public + admin) |
| `CategoryRefResponse` | `id, name, slug` | Breadcrumbs, product category |
| `VendorRefResponse` | `id, storeName` (storeName omitted when vendor-service is degraded) | Search, detail, admin list |
| `AvailabilityResponse` | `availableQuantity (Integer), inStock (Boolean)`, both `@JsonInclude(ALWAYS)` | Detail |
| `InventoryInfoResponse` | `availableQuantity, reservedQuantity, lowStockThreshold` | Create response |
| `ProductSnapshotResponse` | `id, vendorId, sku, name, price, currency, status, purchasable, primaryImageUrl` (exactly the `ProductSnapshotDto` contract) | Internal batch |
| `VisibilityUpdateResponse` | `updatedCount (int)` | Internal visibility |
| `PageResponse<T>` | from `shopmcp-common`: `content, page, size, totalElements, totalPages, first, last` | All lists |

`discountPercent` = `floor((mrp − price) / mrp × 100)`, omitted when `mrp == price`.

### 2.3 Client DTOs (`client/dto`) — must match the remote contracts

| Record | Fields | Remote endpoint |
|---|---|---|
| `VendorSummaryDto` | `id, userId, storeName, status` | vendor `GET /internal/v1/vendors/by-user/{userId}`, `POST /internal/v1/vendors/batch` |
| `VendorBatchRequestDto` | `vendorIds (List<String>, max 100)` | vendor batch |
| `CreateInventoryRequestDto` | `productId, vendorId, initialQuantity, lowStockThreshold` | inventory `POST /internal/v1/inventory` |
| `InventoryDto` | `productId, vendorId, availableQuantity, reservedQuantity, lowStockThreshold` | inventory create response |
| `AvailabilityRequestDto` | `productIds (List<String>, max 100)` | inventory `POST /internal/v1/inventory/availability` |
| `AvailabilityDto` | `productId, availableQuantity, inStock` | inventory availability response |
| `StoreImageCommand` | `path, content (byte[]), commitMessage` | input to `ImageStorageClient.store` |
| `StoredImage` | `path, sha, url` | output of `ImageStorageClient.store` |
| `GithubPutContentRequest` | `message, content (base64), branch` | GitHub `PUT /repos/{owner}/{repo}/contents/{path}` |
| `GithubDeleteContentRequest` | `message, sha, branch` | GitHub `DELETE /repos/{owner}/{repo}/contents/{path}` |
| `GithubContentResponse` | `content (Content: name, path, sha, size, @JsonProperty("download_url") downloadUrl)`, `commit (Commit: sha)`. Unknown fields ignored | GitHub response |

### 2.4 Internal helper records (not exposed over HTTP)

| Record | Package | Fields | Purpose |
|---|---|---|---|
| `ProductFilter` | `repository` | `q, categoryIds, vendorId, statuses, vendorActive, minPrice, maxPrice` | One filter type for public, vendor and admin search. Services build it, `ProductQueryRepository` turns it into SQL |
| `ValidatedImage` | `service` | `type (ImageType), bytes (byte[])` | Output of `ImageValidator` |

## 3. Exceptions

All extend `ShopException` from `shopmcp-common`, and `GlobalExceptionHandler` turns them into RFC 9457 Problem Details.

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `ProductNotFoundException` | `PRODUCT_NOT_FOUND` | 404 | Unknown id; not publicly visible (public API); not owned by the caller's vendor (vendor API) |
| `CategoryNotFoundException` | `CATEGORY_NOT_FOUND` | 404 | Unknown category; inactive category on public GET or on product create/update |
| `CategoryAlreadyExistsException` | `CATEGORY_ALREADY_EXISTS` | 409 | Slug taken (pre-check or `DuplicateKeyException` on `uk_categories_slug`) |
| `CategoryNotEmptyException` | `CATEGORY_NOT_EMPTY` | 409 | Delete with children or products; adding a child under a parent that holds products |
| `CategoryDepthExceededException` | `CATEGORY_DEPTH_EXCEEDED` | 400 | Parent is not top-level; giving a parent to a category that has children; self-parent |
| `CategoryNotLeafException` | `VALIDATION_FAILED` | 400 | Product create/update targets a category that has children (`errors[0].field = "categoryId"`) |
| `SkuAlreadyExistsException` | `SKU_ALREADY_EXISTS` | 409 | `(vendor_id, sku)` exists (pre-check or `DuplicateKeyException`) |
| `VendorNotActiveException` | `VENDOR_NOT_ACTIVE` | 403 | Resolved vendor not `APPROVED`, or vendor-service returns `404 VENDOR_NOT_FOUND` for a `VENDOR`-role user |
| `InvalidImageException` | `INVALID_IMAGE` | 400 | Missing `file` part, empty file, magic bytes not JPEG/PNG/WEBP |
| `ImageTooLargeException` | `IMAGE_TOO_LARGE` | 413 | More than 2,097,152 bytes (`DataBufferLimitException` is mapped to this) |
| `ImageLimitReachedException` | `IMAGE_LIMIT_REACHED` | 409 | Product already has 8 images (checked before upload and re-checked under a row lock) |
| `ImageNotFoundException` | `IMAGE_NOT_FOUND` | 404 | Image id not found **for this product** |
| `ImageStorageException` | `IMAGE_STORAGE_FAILED` | 502 | GitHub non-2xx (after the single conflict retry), timeout, open `github` circuit, missing token |
| `DownstreamUnavailableException` (common) | `DOWNSTREAM_UNAVAILABLE` | 503 | vendor/inventory connect error, 5xx, open circuit (on paths that cannot degrade) |
| `DownstreamTimeoutException` (common) | `DOWNSTREAM_TIMEOUT` | 504 | vendor/inventory timeout (on paths that cannot degrade) |

**Common codes also produced here:** `VALIDATION_FAILED` (Bean Validation, invalid `sort`), `MALFORMED_REQUEST`, `UNAUTHORIZED`, `TOKEN_EXPIRED`, `FORBIDDEN` (missing `VENDOR` role, or caller lacks the admin endpoint's permission), `INVALID_INTERNAL_TOKEN`, `INTERNAL_ERROR`.

**Optimistic locking:** `OptimisticLockingFailureException` on `products.version` is **not** exposed. `PUT` and `PATCH status` are full replacements of the fields they touch, so the service re-reads the row and re-applies the change **once** (`retryWhen(Retry.max(1).filter(OptimisticLockingFailureException.class::isInstance))`). A second failure becomes `INTERNAL_ERROR` and is logged at `ERROR`.

## 4. Mappers

| Mapper | Methods | Responsibility |
|---|---|---|
| `CategoryMapper` | `toResponse(Category)`, `toTree(List<Category>)`, `toRef(Category)` | Builds the two-level tree in memory from one flat query (parents sorted by `displayOrder, name`, children grouped by `parentId`) |
| `ProductMapper` | `toSummary(Product, ProductImage primary, Category, VendorSummaryDto, AvailabilityDto)`, `toDetail(...)`, `toManagedSummary(...)`, `toManaged(Product, Category, List<ProductImage>, List<ProductAttribute>, InventoryDto)`, `toSnapshot(Product, ProductImage primary)`, `newProduct(CreateProductRequest, String vendorId)`, `applyUpdate(Product, UpdateProductRequest)`, `discountPercent(price, mrp)` | Null-safe assembly from separately loaded parts. `availability == null` → `inStock: null` (degraded). `vendor == null` → `VendorRefResponse(id, null)`. `purchasable = status == ACTIVE && vendorActive`. SKU upper-cased, `mrp` defaulted, `currency = "INR"` |
| `ProductImageMapper` | `toResponse(ProductImage)`, `newImage(String imageId, String productId, StoredImage, ImageType, int size, String altText, boolean primary, int displayOrder)` | Image row ↔ response. Never exposes `githubPath` or `githubSha` |
