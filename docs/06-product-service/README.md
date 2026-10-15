# 06 — Product Service

## 1. Purpose

product-service owns the **catalog**: the two-level category tree, the products vendors sell, their attributes, and their images (stored in a GitHub repository for now). It serves the public search and detail APIs that customers and the MCP chat assistant use, the "my products" APIs for vendors, the catalog admin APIs, and the internal snapshot API that cart-service and order-service use to price lines.

## 2. Responsibilities

**Owns (source of truth)**

- Categories: two levels (parent → child), slugs, ordering, active flag. Only callers holding `categories:manage` (system `ADMIN` or a custom role) manage them.
- Products: vendor, category, SKU, name, slug, description, brand, `price`, `mrp`, `currency`, `status` (`ACTIVE` / `INACTIVE`), and the `vendor_active` visibility flag.
- Product attributes: free-form name/value pairs such as `Color = Black`, up to 20 per product.
- Product images: metadata in `product_images` and the binary file in the GitHub images repo, reached through the `ImageStorageClient` abstraction.
- Public visibility rule: a product is visible and purchasable only when `status = ACTIVE` **and** `vendor_active = true`.
- Internal product snapshots (`POST /internal/v1/products/batch`) used to price carts and orders.

**Not responsible for**

| Concern | Owner | How product-service uses it |
|---|---|---|
| Stock levels, reservations, low-stock alerts | inventory-service | Creates the inventory record when a product is created. Reads availability in batches to show `inStock` |
| Vendor identity, approval, suspension | vendor-service | Resolves `userId → vendor` for vendor endpoints. Reads store names in batches. Receives visibility changes on suspend and reactivate |
| Users, roles, JWT issuing | user-service | Validates JWTs through JWKS only |
| Prices on orders | order-service | Order items snapshot the price at checkout. Price changes here never touch existing orders |
| Image CDN / transformations | — (future S3 / Cloudinary) | Images are served straight from `raw.githubusercontent.com` |

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8083` |
| Database | `product_db` (MySQL 8.4, DB user `product_svc`) |
| Base package | `com.shopmcp.product` |
| Eureka name | `product-service` (`spring.application.name`) |
| Gateway prefixes | `/api/v1/products/**`, `/api/v1/categories/**`, `/api/v1/vendor/products/**`, `/api/v1/admin/products/**`, `/api/v1/admin/categories/**` |
| Internal prefix (not routed) | `/internal/v1/products/**` |
| External system | GitHub Contents API (`https://api.github.com`) |
| Circuit breakers | `vendor`, `inventory`, `github` |

## 4. Dependencies

### 4.1 Services this service calls

| Downstream | Endpoint | When | Timeout / retry | On failure |
|---|---|---|---|---|
| vendor-service | `GET /internal/v1/vendors/by-user/{userId}` | Every `/api/v1/vendor/**` request (resolve `vendorId` and check `APPROVED`). Cached 60 s per `userId` | 2 s, 2 retries | `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT`. `404 VENDOR_NOT_FOUND` → `403 VENDOR_NOT_ACTIVE` |
| vendor-service | `POST /internal/v1/vendors/batch` | Public search, public detail, admin product list (store names) | 2 s, 2 retries | **Degraded**: `vendor.storeName` is omitted |
| inventory-service | `POST /internal/v1/inventory` | Vendor creates a product | 2 s, 2 retries (idempotent by `productId`; `409 INVENTORY_ALREADY_EXISTS` counts as success) | Compensate (delete the product) → `503` / `504` |
| inventory-service | `POST /internal/v1/inventory/availability` | Public search (one call per page), public detail | 2 s, 2 retries | **Degraded**: `inStock: null`, `availableQuantity: null` |
| GitHub | `PUT` / `DELETE https://api.github.com/repos/{owner}/{repo}/contents/{path}` | Image upload and delete | 10 s, 1 retry only on `409` / `422` | `502 IMAGE_STORAGE_FAILED` |

### 4.2 Services that call this service

| Caller | Endpoint | Purpose |
|---|---|---|
| cart-service | `POST /internal/v1/products/batch` | Live name, price, image and `purchasable` for cart lines |
| order-service | `POST /internal/v1/products/batch` | Price and vendor snapshot at checkout |
| vendor-service | `PATCH /internal/v1/products/by-vendor/{vendorId}/visibility` | Hide products on suspend (`vendorActive:false`), show them on reactivate (`true`) |
| mcp-server | Public `/api/v1/products/**`, `/api/v1/categories/**`, `/api/v1/vendor/products/**`, `/api/v1/admin/**` via the gateway with the user's JWT | Chat tools such as `search_products`, `get_product`, `vendor_create_product` |

> **No cycle inside one request:** product → vendor happens on vendor product writes and public reads. vendor → product happens only on suspend and reactivate. Neither handler calls back into the other service.

## 5. Configuration

### 5.1 `application.yml` (excerpt)

```yaml
server:
  port: ${SERVER_PORT:8083}

spring:
  application:
    name: product-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/product_db?serverZoneId=UTC
    username: ${DB_USER:product_svc}
    password: ${DB_PASSWORD:product_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/product_db
    user: ${DB_USER:product_svc}
    password: ${DB_PASSWORD:product_pwd}
    locations: classpath:db/migration
  webflux:
    multipart:
      max-in-memory-size: 256KB          # larger parts spill to a temp file
      max-disk-usage-per-part: 3MB       # hard stop well above the 2 MB business limit
      max-parts: 4                       # "file" + "altText" (+ slack)
  jackson:
    default-property-inclusion: non_null
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${AUTH_JWKS_URI:http://localhost:8081/.well-known/jwks.json}

eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URI:http://localhost:8761/eureka}

shopmcp:
  security:
    issuer: shopmcp-auth
    audience: shopmcp-api
    internal-token: ${INTERNAL_TOKEN:change-me-local-only}
  product:
    vendor-cache-ttl: 60s
    batch-max-size: 100
    max-attributes: 20
    images:
      max-per-product: 8
      max-size-bytes: 2097152            # 2 MB
  github:                                # GithubStorageProperties
    api-base-url: https://api.github.com
    raw-base-url: https://raw.githubusercontent.com
    token: ${GITHUB_TOKEN:}              # never logged, never returned
    owner: ${GITHUB_OWNER:shopmcp-dev}
    repo: ${GITHUB_REPO:shopmcp-images}
    branch: ${GITHUB_BRANCH:main}
    path-prefix: products
    timeout: 10s
    conflict-retry-backoff: 1s

resilience4j:
  circuitbreaker:
    instances:
      vendor:    { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      inventory: { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      github:    { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

### 5.2 Environment variables

| Name | Default | Description |
|---|---|---|
| `SERVER_PORT` | `8083` | HTTP port |
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `product_svc` | DB user with grants on `product_db` only |
| `DB_PASSWORD` | `product_pwd` | DB password (local default only) |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS of user-service, a real URL and not `lb://` |
| `EUREKA_URI` | `http://localhost:8761/eureka` | Eureka server |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret for `/internal/**`, sent on outgoing internal calls and checked on incoming ones |
| `GITHUB_TOKEN` | — (**required** for image endpoints) | Fine-grained PAT with **Contents: Read and write** on the images repo **only** |
| `GITHUB_OWNER` | `shopmcp-dev` | GitHub user or org that owns the images repo |
| `GITHUB_REPO` | `shopmcp-images` | **Public** repo that holds images (raw URLs must be readable without auth) |
| `GITHUB_BRANCH` | `main` | Branch that commits go to, also used in raw URLs |

> If `GITHUB_TOKEN` is blank the service still starts (catalog works), but image upload and delete return `502 IMAGE_STORAGE_FAILED` and a `WARN` is logged once at startup.

### 5.3 Two WebClients, never mixed

| Bean | Built from | Base URL | Default headers |
|---|---|---|---|
| Internal clients (`VendorClient`, `InventoryClient`) | `@LoadBalanced WebClient.Builder` from `shopmcp-common` | `lb://vendor-service`, `lb://inventory-service` | `X-Internal-Token`, `X-Correlation-Id` |
| `githubWebClient` (`GithubImageStorageClient`) | A **plain, non-load-balanced** `WebClient.builder()` in `config/GithubClientConfig` | `https://api.github.com` | `Authorization: Bearer <token>`, `Accept: application/vnd.github+json`, `X-GitHub-Api-Version: 2022-11-28`, `User-Agent: shopmcp-product-service` |

> **Do not** build the GitHub client from the internal builder. `@LoadBalanced` would try to resolve `api.github.com` through Eureka, and the builder's default `X-Internal-Token` header would be **sent to GitHub**.

## 6. Package structure

```
product-service/src/main/java/com/shopmcp/product/
├── ProductServiceApplication.java
├── controller/
│   ├── CategoryController.java               # GET /api/v1/categories[/{id}]
│   ├── ProductController.java                # GET /api/v1/products[/{id}]
│   ├── VendorProductController.java          # /api/v1/vendor/products (list, create, update, status)
│   ├── VendorProductImageController.java     # /api/v1/vendor/products/{id}/images/**
│   ├── AdminCategoryController.java          # /api/v1/admin/categories/**
│   ├── AdminProductController.java           # /api/v1/admin/products/**
│   └── InternalProductController.java        # /internal/v1/products/**
├── service/
│   ├── CategoryService.java                  # tree, breadcrumb, leaf checks, admin CRUD
│   ├── ProductQueryService.java              # public search + detail, enrichment, degraded reads
│   ├── VendorProductService.java             # vendor CRUD, ownership, inventory creation + compensation
│   ├── ProductImageService.java              # upload / delete / set primary
│   ├── AdminProductService.java              # admin list + status
│   ├── InternalProductService.java           # batch snapshots, vendor visibility
│   ├── VendorContextService.java             # userId → APPROVED vendor (60 s cache)
│   ├── ImageValidator.java                   # size guard + magic bytes → ImageType
│   └── SlugGenerator.java                    # "boAt Airdopes 141" → "boat-airdopes-141-9f1c2d"
├── repository/
│   ├── CategoryRepository.java               # ReactiveCrudRepository<Category, String>
│   ├── ProductRepository.java                # ReactiveCrudRepository<Product, String> + @Query/@Modifying
│   ├── ProductQueryRepository.java           # dynamic search SQL (R2dbcEntityTemplate / DatabaseClient)
│   ├── ProductImageRepository.java
│   └── ProductAttributeRepository.java
├── entity/
│   ├── BaseEntity.java                       # id + createdAt + updatedAt + Persistable<String>
│   ├── Category.java
│   ├── Product.java                          # @Version
│   ├── ProductImage.java
│   ├── ProductAttribute.java
│   ├── ProductStatus.java                    # ACTIVE, INACTIVE
│   └── ImageType.java                        # JPEG, PNG, WEBP (+ ext, contentType)
├── dto/
│   ├── request/   CreateProductRequest, UpdateProductRequest, UpdateProductStatusRequest,
│   │              ProductAttributeRequest, CreateCategoryRequest, UpdateCategoryRequest,
│   │              ProductSearchCriteria, VendorProductSearchCriteria, AdminProductSearchCriteria,
│   │              ProductBatchRequest, UpdateVendorVisibilityRequest
│   └── response/  ProductSummaryResponse, ProductDetailResponse, ManagedProductSummaryResponse,
│                  ManagedProductResponse, ProductImageResponse, ProductAttributeResponse,
│                  CategoryResponse, CategoryRefResponse, VendorRefResponse, AvailabilityResponse,
│                  InventoryInfoResponse, ProductSnapshotResponse, VisibilityUpdateResponse
├── mapper/
│   ├── CategoryMapper.java
│   ├── ProductMapper.java
│   └── ProductImageMapper.java
├── client/
│   ├── VendorClient.java
│   ├── InventoryClient.java
│   ├── ImageStorageClient.java               # interface (GitHub now, S3 / Cloudinary later)
│   ├── GithubImageStorageClient.java         # @Component implementation
│   └── dto/       VendorSummaryDto, VendorBatchRequestDto, CreateInventoryRequestDto, InventoryDto,
│                  AvailabilityRequestDto, AvailabilityDto, StoredImage,
│                  GithubPutContentRequest, GithubDeleteContentRequest, GithubContentResponse
├── exception/     ProductNotFoundException, CategoryNotFoundException, ... (see 02-class-diagram.md §3)
├── security/
│   ├── SecurityConfig.java                   # path rules (/api/v1/admin/** = authenticated) + @EnableReactiveMethodSecurity
│   └── (CurrentUserResolver comes from shopmcp-common)
└── config/
    ├── ProductProperties.java                # @ConfigurationProperties("shopmcp.product")
    ├── GithubStorageProperties.java          # @ConfigurationProperties("shopmcp.github")
    ├── GithubClientConfig.java               # plain WebClient for api.github.com
    ├── VendorCacheConfig.java                # Caffeine AsyncCache<String, VendorSummaryDto>
    └── OpenApiConfig.java
```

`src/main/resources/db/migration/V1__create_tables.sql` (full DDL in [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md)), plus `db/local/R__seed.sql` for local sample data.

## 7. Business rules

1. **Two category levels only.** A category's parent must itself be top-level (`parent_id IS NULL`). A category that has children cannot be given a parent. Violations → `400 CATEGORY_DEPTH_EXCEEDED`.
2. **Category slugs are globally unique** → `409 CATEGORY_ALREADY_EXISTS`. If the admin omits `slug`, it is generated from `name`.
3. **Products live in leaf categories.** On create and update the category must exist, be `active`, and have no children. A child cannot be added under a parent that already holds products (`409 CATEGORY_NOT_EMPTY`), so this invariant cannot be broken later.
4. **A category can be deleted only if it is empty**: no children and no products in any status → otherwise `409 CATEGORY_NOT_EMPTY`.
5. **Deactivating a category** hides it from the public tree and blocks new products in it. Existing products stay visible (visibility is decided only by rule 6).
6. **Public visibility** = `status = ACTIVE AND vendor_active = true`. Anything else is `404 PRODUCT_NOT_FOUND` on public detail and is excluded from search. Internal snapshots return every known product with `purchasable` set to that same expression.
7. **Products are never hard-deleted** by any API. Vendors and admins set `status = INACTIVE`. The only hard delete is the compensation in rule 13.
8. **SKU is unique per vendor** (`uk_products_vendor_sku`) → `409 SKU_ALREADY_EXISTS`. SKUs are trimmed, upper-cased and **immutable** after creation.
9. **Money:** `price > 0`, `mrp ≥ price` (DB `CHECK` and Bean Validation), `DECIMAL(12,2)`, `currency = 'INR'` (server-set). If `mrp` is omitted it defaults to `price`.
10. **Attributes:** at most 20 per product, names unique per product (case-insensitive through the `ai_ci` collation). `PUT` replaces the whole list.
11. **Vendor endpoints** resolve the caller's vendor through vendor-service (cached 60 s). The vendor must be `APPROVED`, otherwise `403 VENDOR_NOT_ACTIVE`. Every query is filtered by `vendor_id` **in SQL**. Another vendor's product → `404 PRODUCT_NOT_FOUND`.
12. **Product creation also creates its inventory record** (`initialStock` 0–100,000, `lowStockThreshold` default 5) through `POST /internal/v1/inventory`, after the product transaction commits.
13. **Compensation, not distributed transactions:** if the inventory call fails, product-service deletes the product row (attributes cascade) and returns `503 DOWNSTREAM_UNAVAILABLE` (or `504 DOWNSTREAM_TIMEOUT`). There is no XA/2PC across `product_db` and `inventory_db`. See [04-sequence-flows.md §3](04-sequence-flows.md#3-vendor-creates-a-product).
14. **Images:** JPEG, PNG or WEBP only, detected by **magic bytes** (the client's `Content-Type` is ignored) → `400 INVALID_IMAGE`. Max 2 MB → `413 IMAGE_TOO_LARGE`. Max 8 per product → `409 IMAGE_LIMIT_REACHED`.
15. **Exactly one primary image** when a product has images. The first upload becomes primary. Deleting the primary promotes the image with the lowest `display_order`. Enforced in the DB by a unique index on a generated column.
16. **GitHub path** = `products/{vendorId}/{productId}/{imageId}.{ext}`. The `imageId` is generated before upload, so paths never collide.
17. **Search never filters by stock.** Stock lives in inventory-service, and filtering would need a local copy of stock data. `inStock` is enrichment only (one availability call per page). An event-fed stock copy is planned for the Kafka phase.
18. **Degraded reads:** if inventory-service is down, search and detail still return `200` with `inStock: null` (and `availableQuantity: null`). If vendor-service is down, `vendor.storeName` is omitted.
19. **Vendor suspension** (`vendorActive:false` from vendor-service) hides **all** of that vendor's products at once without touching their `status`. Reactivation restores each product's previous visibility.
20. **The GitHub token is a secret.** It is never logged, never put in error `detail`, and never sent to any host other than `api.github.com`.
21. **Admin endpoints are permission‑gated, not role‑gated.** `POST/PUT/DELETE /admin/categories[/{categoryId}]` need `categories:manage`, `GET /admin/products` needs `products:read`, `PATCH /admin/products/{productId}/status` needs `products:moderate` (`@PreAuthorize("hasAuthority('…')")`). System `ADMIN` holds every permission; custom roles (e.g. `CATALOG_MANAGER`) hold a subset. Missing permission → `403 FORBIDDEN`. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

## 8. Scheduled jobs

None in this phase.

> Future: an `OrphanImageSweeper` that lists `products/` in the GitHub repo and deletes files with no `product_images` row. Orphans can appear when a GitHub `PUT` succeeded but the DB insert failed and the cleanup delete also failed (see [04-sequence-flows.md §4](04-sequence-flows.md#4-upload-a-product-image-to-github)).

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | ER diagram, tables, indexes, entity sketches, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Layered class diagrams, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Every public, vendor, admin and internal endpoint |
| [04-sequence-flows.md](04-sequence-flows.md) | Search enrichment, detail, vendor create + compensation, GitHub upload and delete, admin categories, internal batch, vendor suspension |
