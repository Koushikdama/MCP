# 06.2 — Product Service: Class Diagram

Layered structure (`controller → service → repository / client`). Controllers never touch repositories or clients, and services never return entities to controllers. The diagram is split into five views so each stays readable. Generic types are written with `~` (Mermaid syntax): `Mono~ProductDetailResponse~` means `Mono<ProductDetailResponse>`. Mermaid cannot render generics with a comma, so repository supertypes are shown without type arguments (they are all `ReactiveCrudRepository<Entity, String>`).

## 1. Layered class diagrams

### 1.1 Controllers → services

```mermaid
classDiagram
    direction LR

    class CategoryController {
        <<RestController /api/categories>>
        -CategoryService categoryService
        +listTree() Flux~CategoryResponse~
        +getById(String categoryId) Mono~CategoryResponse~
    }
    class ProductController {
        <<RestController /api/products>>
        -ProductQueryService productQueryService
        -CatalogViewerResolver catalogViewerResolver
        +search(ProductSearchCriteria criteria) Mono~PageResponse~ProductSummaryResponse~~
        +getById(String productId) Mono~ProductDetailResponse~
    }
    note for ProductController "Viewer: everything with products:read,\nowner of the own store with store:manage,\notherwise public only"
    class ProductManagementController {
        <<RestController /api/products>>
        -ProductManagementService productManagementService
        -CurrentUserResolver currentUserResolver
        +create(CreateProductRequest request) Mono~ResponseEntity~ManagedProductResponse~~
        +update(String productId, UpdateProductRequest request) Mono~ManagedProductResponse~
        +changeStatus(String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    class ProductImageController {
        <<RestController /api/products/id/images>>
        -ProductImageService productImageService
        -CurrentUserResolver currentUser
        +upload(String productId, Mono~FilePart~ file, String altText) Mono~ResponseEntity~ProductImageResponse~~
        +delete(String productId, String imageId) Mono~ResponseEntity~Void~~
        +setPrimary(String productId, String imageId) Mono~ProductImageResponse~
    }
    class CategoryManagementController {
        <<RestController /api/categories>>
        -CategoryService categoryService
        +create(CreateCategoryRequest request) Mono~ResponseEntity~CategoryResponse~~
        +update(String categoryId, UpdateCategoryRequest request) Mono~CategoryResponse~
        +delete(String categoryId) Mono~ResponseEntity~Void~~
    }
    class InternalProductController {
        <<RestController /internal/products>>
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
        +search(ProductSearchCriteria criteria, CatalogViewer viewer) Mono~PageResponse~ProductSummaryResponse~~
        +findById(String productId, CatalogViewer viewer) Mono~ProductDetailResponse~
    }
    class CatalogViewerResolver {
        -CurrentUserResolver currentUserResolver
        -VendorContextService vendorContextService
        +forSearch(String vendorId) Mono~CatalogViewer~
        +forDetail() Mono~CatalogViewer~
    }
    class CatalogViewer {
        <<record>>
        +boolean seesEverything
        +String ownVendorId
        +viewOf(String vendorId) CatalogView
    }
    class CatalogView {
        <<enumeration>>
        PUBLIC
        FULL
    }
    class ProductManagementService {
        +create(CurrentUser user, CreateProductRequest request) Mono~ManagedProductResponse~
        +update(CurrentUser user, String productId, UpdateProductRequest request) Mono~ManagedProductResponse~
        +changeStatus(CurrentUser user, String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    class ProductImageService {
        +upload(CurrentUser user, String productId, FilePart file, String altText) Mono~ProductImageResponse~
        +delete(CurrentUser user, String productId, String imageId) Mono~Void~
        +setPrimary(CurrentUser user, String productId, String imageId) Mono~ProductImageResponse~
    }
    class ProductModerationService {
        +changeStatus(CurrentUser moderator, String productId, UpdateProductStatusRequest request) Mono~ManagedProductResponse~
    }
    class InternalProductService {
        +findSnapshots(ProductBatchRequest request) Flux~ProductSnapshotResponse~
        +updateVendorVisibility(String vendorId, boolean vendorActive) Mono~VisibilityUpdateResponse~
    }

    CategoryController --> CategoryService
    CategoryManagementController --> CategoryService
    ProductController --> ProductQueryService
    ProductController --> CatalogViewerResolver
    CatalogViewerResolver ..> CatalogViewer
    ProductQueryService ..> CatalogViewer
    CatalogViewer ..> CatalogView
    ProductManagementController --> ProductManagementService
    ProductManagementService --> ProductModerationService
    ProductImageController --> ProductImageService
    InternalProductController --> InternalProductService
```

> **No method security in the service.** Access is decided by the API gateway rule table (see [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list)); `SecurityConfig` is permit-all and ArchUnit forbids `@PreAuthorize` and controllers named `Admin*` or `Vendor*`.
>
> | Controller method | Gateway rule |
> |---|---|
> | `CategoryController.*`, `ProductController.*` | gateway rule `catalog-public` (the service widens the product view when `products:read` is forwarded in `X-User-Permissions`, and for the caller's own store when `store:manage` is forwarded) |
> | `CategoryManagementController.create` / `update` / `delete` | gateway rule `categories-manage` (`categories:manage`) |
> | `ProductManagementController.create` | gateway rule `product-create` (`store:manage`) |
> | `ProductManagementController.update` | gateway rule `product-update` (`store:manage`) |
> | `ProductManagementController.changeStatus` | gateway rule `product-status` (`products:moderate` or `store:manage`); `ProductManagementService` applies moderation rules with `products:moderate`, otherwise owner rules, otherwise `403 FORBIDDEN` |
> | `ProductImageController.*` | gateway rule `product-images` (`store:manage`); the service scopes every query to the caller's own vendor |
>
> Forwarded permissions come from the gateway's `X-User-Permissions` header and are read through `CurrentUserResolver.permissions()` (the Reactor-context copy, present even without `X-User-Id`) or `CurrentUser.permissions()` (only when `X-User-Id` is present). See §1.6. `store:manage` is not a delegable `Permission`, so the service compares the string through the package-private `StorePermission.STORE_MANAGE`.

### 1.2 Services → repositories and clients

```mermaid
classDiagram
    direction LR

    class ProductQueryService
    class CatalogViewerResolver
    class ProductManagementService
    class ProductImageService
    class ProductModerationService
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

    CatalogViewerResolver --> VendorContextService

    ProductManagementService --> VendorContextService
    ProductManagementService --> ProductModerationService
    ProductManagementService --> CategoryService
    ProductManagementService --> ProductRepository
    ProductManagementService --> ProductQueryRepository
    ProductManagementService --> ProductAttributeRepository
    ProductManagementService --> ProductImageRepository
    ProductManagementService --> InventoryClient
    ProductManagementService --> SlugGenerator

    ProductImageService --> VendorContextService
    ProductImageService --> ImageValidator
    ProductImageService --> ProductRepository
    ProductImageService --> ProductImageRepository
    ProductImageService --> ImageStorageClient

    ProductModerationService --> ProductRepository
    ProductModerationService --> CategoryService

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
        <<support>>
        -String code
        -HttpStatus status
        +ShopException(String code, HttpStatus status, String message)
    }
    class DownstreamUnavailableException {
        <<support 503>>
    }
    class DownstreamTimeoutException {
        <<support 504>>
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

### 1.6 Security (gateway trust)

The service validates no JWT and no shared secret. The api-gateway authenticates the caller, strips client-sent `X-User-*` headers and sets them itself; `GatewayUserFilter` (a plain `WebFilter`, order `HIGHEST_PRECEDENCE + 20`, registered in `SecuritySupportConfig`) turns them into the security context. `/internal/**` is protected by the network (`server.address: 127.0.0.1`), not by a token.

```mermaid
classDiagram
    direction LR

    class SecurityConfig {
        <<Configuration>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    note for SecurityConfig "anyExchange().permitAll()"
    class ShopSecurity {
        -ProblemDetailAuthenticationEntryPoint entryPoint
        -ProblemDetailAccessDeniedHandler accessDeniedHandler
        +stateless(ServerHttpSecurity http) ServerHttpSecurity
    }
    class SecuritySupportConfig {
        <<Configuration>>
        +currentUserResolver() CurrentUserResolver
        +gatewayUserFilter() GatewayUserFilter
        +shopSecurity(...) ShopSecurity
    }
    class GatewayUserFilter {
        <<WebFilter, Ordered>>
        +ORDER = HIGHEST_PRECEDENCE + 20
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
    }
    class GatewayHeaders {
        <<final>>
        +USER_ID = "X-User-Id"
        +USER_EMAIL = "X-User-Email"
        +USER_NAME = "X-User-Name"
        +USER_ROLES = "X-User-Roles"
        +USER_PERMISSIONS = "X-User-Permissions"
    }
    class GatewayAuthentication {
        <<AbstractAuthenticationToken>>
        -CurrentUser user
        +getPrincipal() CurrentUser
        +getName() String
    }
    class GatewayPermissions {
        <<final>>
        +withPermissions(Context context, Set~String~ permissions)$ Context
        +current()$ Mono~Set~String~~
    }
    class CurrentUser {
        <<record>>
        +String userId
        +String email
        +String name
        +Set~String~ roles
        +Set~String~ permissions
        +hasPermission(Permission permission) boolean
        +isAdmin() boolean
        +isVendor() boolean
    }
    class CurrentUserResolver {
        +currentUser() Mono~CurrentUser~
        +optionalCurrentUser() Mono~CurrentUser~
        +currentUserId() Mono~String~
        +permissions() Mono~Set~String~~
        +hasPermission(Permission permission) Mono~Boolean~
    }

    SecurityConfig --> ShopSecurity
    SecuritySupportConfig ..> GatewayUserFilter
    GatewayUserFilter ..> GatewayHeaders
    GatewayUserFilter ..> GatewayAuthentication : X-User-Id present
    GatewayUserFilter ..> GatewayPermissions : always
    GatewayAuthentication --> CurrentUser
    CurrentUserResolver ..> GatewayPermissions
    CurrentUserResolver ..> CurrentUser
```

| Class | Behaviour |
|---|---|
| `GatewayUserFilter` | Reads `X-User-Permissions` (comma-split, trimmed) and **always** writes it to the Reactor context through `GatewayPermissions`, even when `X-User-Id` is missing. Only when `X-User-Id` is non-blank does it build a `CurrentUser` (`X-User-Email` / `X-User-Name` URL-decoded as UTF-8, `X-User-Roles` comma-split) and put a `GatewayAuthentication` into the security context. No `X-User-Id` → anonymous |
| `GatewayAuthentication` | Authenticated token whose principal is the `CurrentUser`; authorities are `ROLE_<role>` for each entry of `X-User-Roles`; `getName()` is the `userId`, which `InternalWebClientFactory` forwards as `X-User-Id` on outgoing calls |
| `CurrentUserResolver` | `currentUser()` → `401 UNAUTHORIZED` ProblemDetail when there is no gateway user; `permissions()` reads the Reactor-context set (so `products:read` without `X-User-Id` still widens the catalog view in `CatalogViewerResolver`), while writes use `CurrentUser.permissions()` |
| `ShopSecurity` / `SecurityConfig` | Stateless chain: CSRF, HTTP Basic, form login and logout off, no session repository or request cache, ProblemDetail entry point and access-denied handler, `anyExchange().permitAll()`. No `oauth2ResourceServer`, no JWT decoder, no token filter |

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

public record UpdateProductStatusRequest(                 // both branches of PATCH /api/products/{productId}/status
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
    @Size(min = 2, max = 100) String q,                   // public: catalog tokens; FULL view: name, brand or SKU
    ProductStatus status,                                 // FULL view only (products:read, or own vendorId with store:manage)
    @UUID String categoryId,
    @UUID String vendorId,                                // own vendorId + store:manage → owner view of the own store
    @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal minPrice,
    @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal maxPrice,
    @Min(0) Integer page,                                 // null → 0
    @Min(1) @Max(100) Integer size,                       // null → 20
    @Pattern(regexp = "^(createdAt|updatedAt|name|price)(,(asc|desc))?$") String sort   // null → "createdAt,desc"; updatedAt only in the FULL view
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
| `ProductSummaryResponse` | `id, name, slug, brand, price, mrp, currency, discountPercent (Integer), primaryImageUrl, category (CategoryRefResponse), vendor (VendorRefResponse), inStock (Boolean, @JsonInclude(ALWAYS))`, plus the managed fields `vendorId, sku, status, vendorActive (Boolean), createdAt, updatedAt`, which are `null` (and therefore omitted) in the public view | `GET /api/products` (public and FULL view; FULL also for the owner listing their own `vendorId`) |
| `ProductDetailResponse` | `id, sku, name, slug, description, brand, price, mrp, currency, discountPercent, category (CategoryRefResponse), breadcrumb (List<CategoryRefResponse>), vendor (VendorRefResponse), images (List<ProductImageResponse>), attributes (List<ProductAttributeResponse>), availability (AvailabilityResponse), createdAt, updatedAt`, plus the managed fields `vendorId, status, vendorActive (Boolean)`, omitted in the public view | `GET /api/products/{productId}` (public and FULL view; FULL also for the owning store) |
| `ManagedProductResponse` | `id, vendorId, sku, name, slug, description, brand, price, mrp, currency, status, vendorActive, category (CategoryRefResponse), images, attributes, inventory (InventoryInfoResponse, create only), version, createdAt, updatedAt` | `POST /api/products`, `PUT /api/products/{productId}`, `PATCH /api/products/{productId}/status` |
| `ProductImageResponse` | `id, url, contentType, sizeBytes, altText, primary, displayOrder, createdAt` | Detail, upload, set primary |
| `ProductAttributeResponse` | `name, value` | Detail, managed product |
| `CategoryResponse` | `id, parentId, name, slug, description, displayOrder, active, children (List<CategoryResponse>), breadcrumb (List<CategoryRefResponse>, single-category GET only), createdAt, updatedAt` | Categories (public + management) |
| `CategoryRefResponse` | `id, name, slug` | Breadcrumbs, product category |
| `VendorRefResponse` | `id, storeName` (storeName omitted when vendor-service is degraded) | Search, detail |
| `AvailabilityResponse` | `availableQuantity (Integer), inStock (Boolean)`, both `@JsonInclude(ALWAYS)` | Detail |
| `InventoryInfoResponse` | `availableQuantity, reservedQuantity, lowStockThreshold` | Create response |
| `ProductSnapshotResponse` | `id, vendorId, sku, name, price, currency, status, purchasable, primaryImageUrl` (exactly the `ProductSnapshotDto` contract) | Internal batch |
| `VisibilityUpdateResponse` | `updatedCount (int)` | Internal visibility |
| `PageResponse<T>` | the service's own `dto/response/PageResponse`: `content, page, size, totalElements, totalPages, first, last` | All lists |

`discountPercent` = `floor((mrp − price) / mrp × 100)`, omitted when `mrp == price`.

### 2.3 Client DTOs (`client/dto`) — must match the remote contracts

| Record | Fields | Remote endpoint |
|---|---|---|
| `VendorSummaryDto` | `id, userId, storeName, status` | vendor `GET /internal/vendors/by-user/{userId}`, `POST /internal/vendors/batch` |
| `VendorBatchRequestDto` | `vendorIds (List<String>, max 100)` | vendor batch |
| `CreateInventoryRequestDto` | `productId, vendorId, initialQuantity, lowStockThreshold` | inventory `POST /internal/inventory` |
| `InventoryDto` | `productId, vendorId, availableQuantity, reservedQuantity, lowStockThreshold` | inventory create response |
| `AvailabilityRequestDto` | `productIds (List<String>, max 100)` | inventory `POST /internal/inventory/availability` |
| `AvailabilityDto` | `productId, availableQuantity, inStock` | inventory availability response |
| `StoreImageCommand` | `path, content (byte[]), commitMessage` | input to `ImageStorageClient.store` |
| `StoredImage` | `path, sha, url` | output of `ImageStorageClient.store` |
| `GithubPutContentRequest` | `message, content (base64), branch` | GitHub `PUT /repos/{owner}/{repo}/contents/{path}` |
| `GithubDeleteContentRequest` | `message, sha, branch` | GitHub `DELETE /repos/{owner}/{repo}/contents/{path}` |
| `GithubContentResponse` | `content (Content: name, path, sha, size, @JsonProperty("download_url") downloadUrl)`, `commit (Commit: sha)`. Unknown fields ignored | GitHub response |

### 2.4 Internal helper records (not exposed over HTTP)

| Record | Package | Fields | Purpose |
|---|---|---|---|
| `ProductFilter` | `repository` | `q, categoryIds, vendorId, statuses, vendorActive, minPrice, maxPrice` | One filter type for public, vendor and FULL-view search. Services build it, `ProductQueryRepository` turns it into SQL |
| `ValidatedImage` | `service` | `type (ImageType), bytes (byte[])` | Output of `ImageValidator` |

## 3. Exceptions

Reviews and wishlist: `ReviewNotAllowedException` → `403 REVIEW_NOT_ALLOWED`, `ReviewNotFoundException` → `404 REVIEW_NOT_FOUND`, `ReviewAlreadyExistsException` → `409 REVIEW_ALREADY_EXISTS`, `ReviewHiddenException` → `409 REVIEW_HIDDEN`, `WishlistFullException` → `409 WISHLIST_FULL`.

All extend the service's own `exception/ShopException`, and `GlobalExceptionHandler` turns them into RFC 9457 Problem Details.

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `ProductNotFoundException` | `PRODUCT_NOT_FOUND` | 404 | Unknown id; not publicly visible (public API); not owned by the caller's vendor (vendor API) |
| `CategoryNotFoundException` | `CATEGORY_NOT_FOUND` | 404 | Unknown category; inactive category on public GET or on product create/update |
| `CategoryAlreadyExistsException` | `CATEGORY_ALREADY_EXISTS` | 409 | Slug taken (pre-check or `DuplicateKeyException` on `uk_categories_slug`) |
| `CategoryNotEmptyException` | `CATEGORY_NOT_EMPTY` | 409 | Delete with children or products; adding a child under a parent that holds products |
| `CategoryDepthExceededException` | `CATEGORY_DEPTH_EXCEEDED` | 400 | Parent is not top-level; giving a parent to a category that has children; self-parent |
| `CategoryNotLeafException` | `VALIDATION_FAILED` | 400 | Product create/update targets a category that has children (`errors[0].field = "categoryId"`) |
| `SkuAlreadyExistsException` | `SKU_ALREADY_EXISTS` | 409 | `(vendor_id, sku)` exists (pre-check or `DuplicateKeyException`) |
| `VendorNotActiveException` | `VENDOR_NOT_ACTIVE` | 403 | Resolved vendor not `APPROVED`, or vendor-service returns `404 VENDOR_NOT_FOUND` for the caller (writes only; reads fall back to the public view) |
| `InvalidImageException` | `INVALID_IMAGE` | 400 | Missing `file` part, empty file, magic bytes not JPEG/PNG/WEBP |
| `ImageTooLargeException` | `IMAGE_TOO_LARGE` | 413 | More than 2,097,152 bytes (`DataBufferLimitException` is mapped to this) |
| `ImageLimitReachedException` | `IMAGE_LIMIT_REACHED` | 409 | Product already has 8 images (checked before upload and re-checked under a row lock) |
| `ImageNotFoundException` | `IMAGE_NOT_FOUND` | 404 | Image id not found **for this product** |
| `ImageStorageException` | `IMAGE_STORAGE_FAILED` | 502 | GitHub non-2xx (after the single conflict retry), timeout, open `github` circuit, missing token |
| `DownstreamUnavailableException` (common) | `DOWNSTREAM_UNAVAILABLE` | 503 | vendor/inventory connect error, 5xx, open circuit (on paths that cannot degrade) |
| `DownstreamTimeoutException` (common) | `DOWNSTREAM_TIMEOUT` | 504 | vendor/inventory timeout (on paths that cannot degrade) |

**Common codes also produced here:** `VALIDATION_FAILED` (Bean Validation, invalid `sort`), `MALFORMED_REQUEST`, `UNAUTHORIZED` (an endpoint needs the caller and the request has no `X-User-Id`), `FORBIDDEN` (only the status `PATCH` when neither `products:moderate` nor `store:manage` is forwarded), `INTERNAL_ERROR`. The service validates no token, so it never returns `TOKEN_EXPIRED` (only the gateway does), and there is no internal-token error code. Every other `403 FORBIDDEN` comes from the gateway rule table.

**Optimistic locking:** `OptimisticLockingFailureException` on `products.version` is **not** exposed. `PUT` and `PATCH status` are full replacements of the fields they touch, so the service re-reads the row and re-applies the change **once** (`retryWhen(Retry.max(1).filter(OptimisticLockingFailureException.class::isInstance))`). A second failure becomes `INTERNAL_ERROR` and is logged at `ERROR`.

## 4. Mappers

| Mapper | Methods | Responsibility |
|---|---|---|
| `CategoryMapper` | `toResponse(Category)`, `toTree(List<Category>)`, `toRef(Category)` | Builds the two-level tree in memory from one flat query (parents sorted by `displayOrder, name`, children grouped by `parentId`) |
| `ProductMapper` | `toSummary(Product, ProductImage primary, Category, VendorSummaryDto, AvailabilityDto)`, `toFullSummary(...)` (same plus the managed fields, `CatalogView.FULL`), `toDetail(...)`, `toFullDetail(...)`, `toManaged(Product, Category, List<ProductImage>, List<ProductAttribute>, InventoryDto)`, `toSnapshot(Product, ProductImage primary)`, `newProduct(CreateProductRequest, String vendorId)`, `applyUpdate(Product, UpdateProductRequest)`, `discountPercent(price, mrp)` | Null-safe assembly from separately loaded parts. `availability == null` → `inStock: null` (degraded). `vendor == null` → `VendorRefResponse(id, null)`. `purchasable = status == ACTIVE && vendorActive`. SKU upper-cased, `mrp` defaulted, `currency = "INR"` |
| `ProductImageMapper` | `toResponse(ProductImage)`, `newImage(String imageId, String productId, StoredImage, ImageType, int size, String altText, boolean primary, int displayOrder)` | Image row ↔ response. Never exposes `githubPath` or `githubSha` |
