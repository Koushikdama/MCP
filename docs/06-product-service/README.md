# 06 — Product Service

## 1. Purpose

product-service owns the **catalog**: the two-level category tree, the products vendors sell, their attributes, and their images (stored in a GitHub repository for now). It serves one set of product endpoints under `/api/products` for everybody: the public search and detail that customers and the MCP chat assistant use, the same endpoints widened for staff holding `products:read` and for a vendor looking at their own store, product writes for approved vendors (shop owners, `store:manage`), one status endpoint for both moderators and owners, category CRUD, and the internal snapshot API that cart-service and order-service use to price lines. There are no role-specific endpoints (`/api/admin/**`, `/api/vendor/**`).

## 2. Responsibilities

**Owns (source of truth)**

- Categories: two levels (parent → child), slugs, ordering, active flag. Managed through `POST/PUT/DELETE /api/categories[/{categoryId}]`, which the gateway rule `categories-manage` restricts to callers holding `categories:manage`.
- Products: vendor, category, SKU, name, slug, description, brand, `price`, `mrp`, `currency`, `status` (`ACTIVE` / `INACTIVE`), and the `vendor_active` visibility flag.
- Product attributes: free-form name/value pairs such as `Color = Black`, up to 20 per product.
- Product images: metadata in `product_images` and the binary file in the GitHub images repo, reached through the `ImageStorageClient` abstraction.
- Public visibility rule: a product is visible and purchasable only when `status = ACTIVE` **and** `vendor_active = true`.
- Reviews (`reviews`): one per customer and product, only after delivery, with moderation. `ratingSum` and `ratingCount` are kept on the product.
- Wishlists (`wishlist_items`) and the back-in-stock notifications sent to the customers who saved a product.
- Internal product snapshots (`POST /internal/products/batch`) used to price carts and orders.

**Not responsible for**

| Concern | Owner | How product-service uses it |
|---|---|---|
| Stock levels, reservations, low-stock alerts | inventory-service | Creates the inventory record when a product is created. Reads availability in batches to show `inStock` |
| Vendor identity, approval, suspension | vendor-service | Resolves `userId → vendor` for product writes and for owner-scoped reads. Reads store names in batches. Receives visibility changes on suspend and reactivate |
| Users, roles, ID tokens | user-service / Firebase Auth | None. Tokens are validated only by the api-gateway; product-service reads the caller from the `X-User-*` headers the gateway sets |
| Prices on orders | order-service | Order items snapshot the price at checkout. Price changes here never touch existing orders |
| Image CDN / transformations | — (future S3 / Cloudinary) | Images are served straight from `raw.githubusercontent.com` |

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8083` |
| Database | `product_db` (MySQL 8.4, DB user `product_svc`) |
| Base package | `com.shopmcp.product` |
| Application name | `product-service` (`spring.application.name`) |
| Bind address | `127.0.0.1` (`server.address`): reachable only from the same machine (gateway and other services); `SERVER_ADDRESS=0.0.0.0` inside a private container network where only the gateway is exposed |
| Gateway prefixes | `/api/products/**`, `/api/categories/**`, `/api/reviews/**`, `/api/wishlist/**` |
| Internal prefix (not routed, hidden from `/v3/api-docs` by `springdoc.paths-to-exclude: /internal/**`) | `/internal/products/**` |
| External system | GitHub Contents API (`https://api.github.com`) |
| Circuit breakers | `vendor`, `inventory`, `github` |

## 4. Dependencies

### 4.1 Services this service calls

| Downstream | Endpoint | When | Timeout / retry | On failure |
|---|---|---|---|---|
| vendor-service | `GET /internal/vendors/by-user/{userId}` | Product writes and owner status changes (resolve `vendorId` and check `APPROVED`); reads by a `store:manage` caller (detail always, search only with `vendorId`). Cached 60 s per `userId` | 2 s, 2 retries | `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT`. `404 VENDOR_NOT_FOUND` → `403 VENDOR_NOT_ACTIVE` |
| vendor-service | `POST /internal/vendors/batch` | Product search and detail, public and widened view (store names) | 2 s, 2 retries | **Degraded**: `vendor.storeName` is omitted |
| inventory-service | `POST /internal/inventory` | `POST /api/products` | 2 s, 2 retries (idempotent by `productId`; `409 INVENTORY_ALREADY_EXISTS` counts as success) | Compensate (delete the product) → `503` / `504` |
| inventory-service | `POST /internal/inventory/availability` | Product search (one call per page) and detail, public and widened view | 2 s, 2 retries | **Degraded**: `inStock: null`, `availableQuantity: null` |
| order-service | `GET /internal/orders/deliveries?userId=&productId=` | A customer creates a review | 5 s, 2 retries | `503` / `504`, no review is stored |
| vendor-service | `PUT /internal/vendors/{vendorId}/rating` | After every review change, in the background | Background | `WARN`; the next review change sends the right value |
| notification-service | `POST /internal/notifications` | `REVIEW_RECEIVED` to the vendor, `BACK_IN_STOCK` to customers | 5 s, no retry | `WARN`; a failed back-in-stock notification can be sent again the next time |
| GitHub | `PUT` / `DELETE https://api.github.com/repos/{owner}/{repo}/contents/{path}` | Image upload and delete | 10 s, 1 retry only on `409` / `422` | `502 IMAGE_STORAGE_FAILED` |

### 4.2 Services that call this service

| Caller | Endpoint | Purpose |
|---|---|---|
| cart-service | `POST /internal/products/batch` | Live name, price, image and `purchasable` for cart lines |
| order-service | `POST /internal/products/batch` | Price and vendor snapshot at checkout |
| vendor-service | `PATCH /internal/products/by-vendor/{vendorId}/visibility` | Hide products on suspend (`vendorActive:false`), show them on reactivate (`true`) |
| inventory-service | `POST /internal/products/{productId}/back-in-stock` | Available stock went from 0 to more than 0 |
| mcp-server | `/api/products/**`, `/api/categories/**` via the gateway with the user's JWT | Chat tools such as `search_products`, `get_product`, `create_product` |

> **No cycle inside one request:** product → vendor happens on vendor product writes and public reads. vendor → product happens only on suspend and reactivate. Neither handler calls back into the other service.

## 5. Configuration

### 5.1 `application.yml` (excerpt)

The file holds **literal values**; there are no `${VAR:default}` placeholders. Secrets that are not shown here (Firebase credentials path, GitHub token) are set in the same file and never logged.

```yaml
server:
  port: 8083
  address: 127.0.0.1                     # loopback only; SERVER_ADDRESS=0.0.0.0 inside a private container network

spring:
  application:
    name: product-service
  jackson:
    default-property-inclusion: non_null
  webflux:
    multipart:
      max-in-memory-size: 256KB          # larger parts spill to a temp file
      max-disk-usage-per-part: 3MB       # hard stop well above the 2 MB business limit
      max-parts: 4                       # "file" + "altText" (+ slack)

shopmcp:
  firebase:
    project-id: <product Firebase project id>
    credentials-path: <service account JSON path>
  services:
    vendor-service: http://localhost:8082
    inventory-service: http://localhost:8084
    order-service: http://localhost:8086
    notification-service: http://localhost:8088
  downstream:
    inventory-create-timeout: 5s
    default-timeout: 5s
  product:
    vendor-cache-ttl: 60s
    default-low-stock-threshold: 5
    images:
      max-per-product: 8
      max-size-bytes: 2097152            # 2 MB
    wishlist:
      max-items: 200
      renotify-after: 24h
      notify-page-size: 100
      notify-concurrency: 4
  github:                                # GithubStorageProperties
    api-base-url: https://api.github.com
    raw-base-url: https://raw.githubusercontent.com
    token: <fine-grained PAT>            # set in the yml, never logged, never returned
    owner: koushikdama2003
    repo: shopmcp-images
    branch: main
    path-prefix: products
    timeout: 10s
    conflict-retry-backoff: 1s

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui:
    path: /swagger-ui.html
```

There is no `spring.security.oauth2.resourceserver`, no `shopmcp.security` block and no internal token: the service validates neither JWTs nor a shared secret (§7 rule 21). `shopmcp.firebase.emulator-host` is not in the file; unset means real Firestore. The circuit breakers `vendor`, `inventory` and `github` are configured in code (`DownstreamGuard`), not in the yml.

### 5.2 Overrides

Any property can be overridden without editing the file through Spring's relaxed binding of its path (environment variable = the property path upper-cased, `.` and `-` removed or turned into `_`). The old variable names (`INTERNAL_TOKEN`, `AUTH_JWKS_URI`, `EUREKA_URI`, `GITHUB_TOKEN`, `GITHUB_OWNER`, …) are no longer read.

| Variable | Property | Typical use |
|---|---|---|
| `SERVER_PORT` | `server.port` | Another HTTP port |
| `SERVER_ADDRESS` | `server.address` | `0.0.0.0` when the service runs in a container or Kubernetes pod inside the private network (only the gateway is exposed) |
| `SHOPMCP_FIREBASE_PROJECTID` | `shopmcp.firebase.project-id` | Firebase project of product-service |
| `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `shopmcp.firebase.credentials-path` | Service account JSON (required unless an emulator is used) |
| `SHOPMCP_FIREBASE_EMULATORHOST` | `shopmcp.firebase.emulator-host` | `host:port` of a Firestore emulator, e.g. `127.0.0.1:9180`. Not in `application.yml`; unset = real Firestore |
| `SHOPMCP_SERVICES_VENDORSERVICE` | `shopmcp.services.vendor-service` | vendor-service base URL |
| `SHOPMCP_SERVICES_INVENTORYSERVICE` | `shopmcp.services.inventory-service` | inventory-service base URL |
| `SHOPMCP_GITHUB_TOKEN` | `shopmcp.github.token` | Fine-grained PAT with **Contents: Read and write** on the images repo **only** |
| `SHOPMCP_GITHUB_OWNER` | `shopmcp.github.owner` | GitHub user or org that owns the images repo (`koushikdama2003`) |
| `SHOPMCP_GITHUB_REPO` | `shopmcp.github.repo` | **Public** repo that holds images (`shopmcp-images`; raw URLs must be readable without auth) |
| `SHOPMCP_GITHUB_BRANCH` | `shopmcp.github.branch` | Branch that commits go to, also used in raw URLs |

> If the GitHub token is blank the service still starts (catalog works), but image upload and delete return `502 IMAGE_STORAGE_FAILED` and a `WARN` is logged once at startup.

> **Tests** load `src/test/resources/config/application.yml`, which overrides `shopmcp.github.token` and `shopmcp.github.owner` with test values, so no test ever uses the real token or repo.

### 5.3 Two WebClients, never mixed

| Bean | Built from | Base URL | Default headers |
|---|---|---|---|
| Internal clients (`VendorClient`, `InventoryClient`) | `InternalWebClientFactory` in product-service's `client` package | `shopmcp.services.vendor-service`, `shopmcp.services.inventory-service` | Per request: `X-Correlation-Id`, and `X-User-Id` only when the request came from a gateway user (no token header) |
| `githubWebClient` (`GithubImageStorageClient`) | A **plain** `WebClient.builder()` clone in `config/GithubClientConfig`, without the internal context filter | `https://api.github.com` | `Authorization: Bearer <token>`, `Accept: application/vnd.github+json`, `X-GitHub-Api-Version: 2022-11-28`, `User-Agent: shopmcp-product-service` |

> **Do not** build the GitHub client from `InternalWebClientFactory`. Its filter would forward the caller's `X-User-Id` and `X-Correlation-Id` to GitHub, and the internal 3 s timeout is too short for uploads.

## 6. Package structure

```
product-service/src/main/java/com/shopmcp/product/
├── ProductServiceApplication.java
├── controller/
│   ├── CategoryController.java               # GET /api/categories[/{id}]
│   ├── CategoryManagementController.java     # POST /api/categories, PUT/DELETE /api/categories/{id}
│   ├── ProductController.java                # GET /api/products[/{id}] (public, full or owner view)
│   ├── ProductManagementController.java      # POST /api/products, PUT /api/products/{id}, PATCH /api/products/{id}/status
│   ├── ProductImageController.java           # /api/products/{id}/images/**
│   └── InternalProductController.java        # /internal/products/**
├── service/
│   ├── CategoryService.java                  # tree, breadcrumb, leaf checks, category CRUD
│   ├── ProductQueryService.java              # search + detail for a CatalogViewer, enrichment
│   ├── CatalogViewer.java                    # who reads: public only, everything (products:read) or owner of a vendorId
│   ├── CatalogViewerResolver.java            # forwarded permissions + gateway user → CatalogViewer
│   ├── CatalogView.java                      # PUBLIC or FULL, decided per vendorId by CatalogViewer
│   ├── ProductManagementService.java         # create / update in own store, status dispatch (moderation or owner)
│   ├── ProductImageService.java              # upload / delete / set primary (own store)
│   ├── ProductModerationService.java         # status change of any product, audit log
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
│   │              ProductSearchCriteria,
│   │              ProductBatchRequest, UpdateVendorVisibilityRequest
│   └── response/  ProductSummaryResponse, ProductDetailResponse,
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
│   ├── SecurityConfig.java                   # stateless, anyExchange().permitAll(); no JWT or token validation
│   ├── ShopSecurity.java                     # csrf/basic/form/logout off, ProblemDetail entry point + access-denied handler
│   ├── SecuritySupportConfig.java            # beans: GatewayUserFilter, CurrentUserResolver, ShopSecurity, handlers
│   ├── GatewayUserFilter.java                # X-User-* headers → GatewayAuthentication; X-User-Permissions → Reactor context
│   ├── GatewayAuthentication.java            # authenticated token, principal CurrentUser, authorities ROLE_<role>
│   ├── GatewayHeaders.java                   # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── GatewayPermissions.java               # Reactor-context holder of the forwarded permission set
│   ├── CurrentUser.java                      # record: userId, email, name, roles, permissions
│   ├── CurrentUserResolver.java              # caller identity (401 UNAUTHORIZED when required and absent) + forwarded permissions
│   ├── ProblemDetailAuthenticationEntryPoint.java, ProblemDetailAccessDeniedHandler.java
│   └── Permission.java, SystemRole.java
└── config/
    ├── ProductProperties.java                # @ConfigurationProperties("shopmcp.product")
    ├── GithubStorageProperties.java          # @ConfigurationProperties("shopmcp.github")
    ├── ServiceUrls.java                      # @ConfigurationProperties("shopmcp.services")
    ├── FirebaseProperties.java               # @ConfigurationProperties("shopmcp.firebase")
    ├── GithubClientConfig.java               # plain WebClient for api.github.com
    ├── VendorCacheConfig.java                # Caffeine AsyncCache<String, VendorSummaryDto>
    └── OpenApiConfig.java
```

`src/main/resources/db/migration/V1__create_tables.sql` (full DDL in [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md)), plus `db/local/R__seed.sql` for local sample data.

## 7. Business rules

1. **Two category levels only.** A category's parent must itself be top-level (`parent_id IS NULL`). A category that has children cannot be given a parent. Violations → `400 CATEGORY_DEPTH_EXCEEDED`.
2. **Category slugs are globally unique** → `409 CATEGORY_ALREADY_EXISTS`. If the caller omits `slug`, it is generated from `name`.
3. **Products live in leaf categories.** On create and update the category must exist, be `active`, and have no children. A child cannot be added under a parent that already holds products (`409 CATEGORY_NOT_EMPTY`), so this invariant cannot be broken later.
4. **A category can be deleted only if it is empty**: no children and no products in any status → otherwise `409 CATEGORY_NOT_EMPTY`.
5. **Deactivating a category** hides it from the public tree and blocks new products in it. Existing products stay visible (visibility is decided only by rule 6).
6. **Public visibility** = `status = ACTIVE AND vendor_active = true`. Anything else is `404 PRODUCT_NOT_FOUND` on public detail and is excluded from search. Callers whose forwarded permissions include `products:read` get the widened view (rule 21) and see every product. A `store:manage` caller gets the same widened view for their own store only (rule 11). Internal snapshots return every known product with `purchasable` set to that same expression.
7. **Products are never hard-deleted** by any API. Owners (own products) and moderators (any product) set `status = INACTIVE` through the same `PATCH /api/products/{productId}/status`. A moderator's `INACTIVE` also sets `deactivatedByAdmin`; the owner then cannot set `ACTIVE` (`409 PRODUCT_DEACTIVATED_BY_ADMIN`) until a moderator does, which clears it. The only hard delete is the compensation in rule 13.
8. **SKU is unique per vendor** (`uk_products_vendor_sku`) → `409 SKU_ALREADY_EXISTS`. SKUs are trimmed, upper-cased and **immutable** after creation.
9. **Money:** `price > 0`, `mrp ≥ price` (DB `CHECK` and Bean Validation), `DECIMAL(12,2)`, `currency = 'INR'` (server-set). If `mrp` is omitted it defaults to `price`.
10. **Attributes:** at most 20 per product, names unique per product (case-insensitive through the `ai_ci` collation). `PUT` replaces the whole list.
11. **Store scope is decided here, access at the gateway.** Product writes (`POST`, `PUT`, image endpoints, and the owner branch of the status `PATCH`) resolve the caller's vendor through vendor-service (cached 60 s). The vendor must be `APPROVED`, otherwise `403 VENDOR_NOT_ACTIVE`. Every write query is filtered by `vendorId`; another store's product → `404 PRODUCT_NOT_FOUND`. On reads, a caller with `store:manage` gets the owner view: `GET /api/products?vendorId={ownVendorId}` lists their own products in every status with the managed fields (the old vendor list filters `q`, `status`, `categoryId`, `page`, `size`, `sort` all work), and `GET /api/products/{productId}` shows their own product in any status. `vendorId` of someone else's store gives the public view filtered by that store. If the vendor lookup says not approved, the read falls back to the public view.
    The status `PATCH` picks its rules from the forwarded permissions: `products:moderate` → moderation of any product; otherwise `store:manage` → own product only (`404` for others); neither → `403 FORBIDDEN`.
12. **Product creation also creates its inventory record** (`initialStock` 0–100,000, `lowStockThreshold` default 5) through `POST /internal/inventory`, after the product transaction commits.
13. **Compensation, not distributed transactions:** if the inventory call fails, product-service deletes the product row (attributes cascade) and returns `503 DOWNSTREAM_UNAVAILABLE` (or `504 DOWNSTREAM_TIMEOUT`). There is no XA/2PC across `product_db` and `inventory_db`. See [04-sequence-flows.md §3](04-sequence-flows.md#3-owner-creates-a-product).
14. **Images:** JPEG, PNG or WEBP only, detected by **magic bytes** (the client's `Content-Type` is ignored) → `400 INVALID_IMAGE`. Max 2 MB → `413 IMAGE_TOO_LARGE`. Max 8 per product → `409 IMAGE_LIMIT_REACHED`.
15. **Exactly one primary image** when a product has images. The first upload becomes primary. Deleting the primary promotes the image with the lowest `display_order`. Enforced in the DB by a unique index on a generated column.
16. **GitHub path** = `products/{vendorId}/{productId}/{imageId}.{ext}`. The `imageId` is generated before upload, so paths never collide.
17. **Search never filters by stock.** Stock lives in inventory-service, and filtering would need a local copy of stock data. `inStock` is enrichment only (one availability call per page). An event-fed stock copy is planned for the Kafka phase.
18. **Degraded reads:** if inventory-service is down, search and detail still return `200` with `inStock: null` (and `availableQuantity: null`). If vendor-service is down, `vendor.storeName` is omitted.
19. **Vendor suspension** (`vendorActive:false` from vendor-service) hides **all** of that vendor's products at once without touching their `status`. Reactivation restores each product's previous visibility.
20. **The GitHub token is a secret.** It is never logged, never put in error `detail`, and never sent to any host other than `api.github.com`.
21. **Access control lives in the API gateway; there are no role-specific endpoints** (no `/api/admin/**`, no `/api/vendor/**`). The service has no role or permission annotations, and no controller is named after a role (checked by `ArchitectureTest`). The gateway rule table decides who may call what:

    | Endpoint | Gateway rule | Required |
    |---|---|---|
    | `GET /api/products/**`, `GET /api/categories/**` | `catalog-public` | public |
    | `POST /api/products` | `product-create` | `store:manage` |
    | `PUT /api/products/{productId}` | `product-update` | `store:manage` |
    | `PATCH /api/products/{productId}/status` | `product-status` | `products:moderate` or `store:manage` |
    | `POST /api/products/{productId}/reviews`, `/api/products/{productId}/reviews/me` | own rule, before `catalog-public` | `reviews:write:own` |
    | `GET /api/reviews` | own rule | `reviews:moderate` or `store:manage` |
    | `PATCH /api/reviews/{reviewId}/status` | own rule | `reviews:moderate` |
    | `/api/wishlist`, `/api/wishlist/{productId}` | own rule | `wishlist:manage:own` |
    | `/api/products/{productId}/images`, `/api/products/{productId}/images/**` | `product-images` | `store:manage` |
    | `POST /api/categories`, `PUT` / `DELETE /api/categories/{categoryId}` | `categories-manage` | `categories:manage` |

    The api-gateway is the only entry point and the only place that authenticates and authorises: it validates the Firebase ID token, runs the logout/disable session check, applies the rule table above, strips any client-sent `X-User-*` headers and, for authenticated calls, sets `X-User-Id` (token `sub`), `X-User-Email` / `X-User-Name` (URL-encoded UTF-8, omitted if absent), `X-User-Roles` and `X-User-Permissions` (comma-joined effective permissions, `ADMIN` already expanded). product-service validates nothing: `GatewayUserFilter` builds the `CurrentUser` from these headers (authorities `ROLE_<role>`), and without `X-User-Id` the caller is anonymous; endpoints that need the caller's identity then return `401 UNAUTHORIZED`. `X-User-Permissions` is put into the Reactor context on its own, so it is read even when `X-User-Id` is missing: `products:read` alone widens the catalog view, while the owner view and every write still need `X-User-Id`. One endpoint per resource: `GET /api/products` and `GET /api/products/{productId}` return the public view by default and the widened view (any status, hidden products, the `status` filter, the `updatedAt` sort, and the managed fields `vendorId`, `sku`, `status`, `vendorActive`, `createdAt`, `updatedAt`) when `products:read` is forwarded, or for the caller's own store when `store:manage` is forwarded (rule 11). The headers are trusted because the service binds to `127.0.0.1` (§3) and is reachable only through the gateway or from the other services. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

22. **Reviews:** one per customer and product (`409 REVIEW_ALREADY_EXISTS`), only when order-service reports a delivery and never for a product of the caller's own store (`403 REVIEW_NOT_ALLOWED`). The review id is derived from user and product, so two requests at the same time still give one review. The author is shown by first name only.
23. **Hidden reviews** are not public and do not count in the rating. The customer can still edit one, and it stays hidden, but cannot delete it (`409 REVIEW_HIDDEN`).
24. **Product rating:** `ratingSum` and `ratingCount` change in the same transaction as the review. Product edits keep the stored values. `ratingAverage` has one decimal and is `0.0` without reviews.
25. **Wishlist:** at most 200 products per customer (`409 WISHLIST_FULL`). Only visible products can be saved; one that is hidden later keeps only its name in the list.
26. **Back in stock:** each customer who saved the product gets at most one `BACK_IN_STOCK` notification per product in 24 hours. The time is claimed in a transaction before sending and released if sending fails.

## 8. Scheduled jobs

None in this phase.

> Future: an `OrphanImageSweeper` that lists `products/` in the GitHub repo and deletes files with no `product_images` row. Orphans can appear when a GitHub `PUT` succeeded but the DB insert failed and the cleanup delete also failed (see [04-sequence-flows.md §4](04-sequence-flows.md#4-upload-a-product-image-to-github)).

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | ER diagram, tables, indexes, entity sketches, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Layered class diagrams, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Every product, category and internal endpoint |
| [04-sequence-flows.md](04-sequence-flows.md) | Search enrichment, detail, owner create + compensation, GitHub upload and delete, category management, internal batch, vendor suspension |
