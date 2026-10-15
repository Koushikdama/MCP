# 05.2 — Vendor Service: Class Diagram

Layered structure: `controller → service → repository / client`. Controllers never touch repositories or clients. Services never return entities. Every method is non‑blocking and returns `Mono` / `Flux`.

## 1. Layered class diagram

### 1.1 Controllers, services, repositories, clients

```mermaid
classDiagram
    direction TB

    class VendorController {
        <<RestController>>
        +list(int page, int size, String search) Mono~PageResponse~VendorPublicResponse~~
        +getById(String vendorId) Mono~VendorPublicResponse~
        +apply(ApplyVendorRequest request) Mono~ResponseEntity~VendorResponse~~
        +getMine() Mono~VendorResponse~
        +updateMine(UpdateVendorProfileRequest request) Mono~VendorResponse~
    }
    class AdminVendorController {
        <<RestController>>
        +list(VendorStatus status, String search, int page, int size, String sort) Mono~PageResponse~VendorAdminResponse~~
        +getById(String vendorId) Mono~VendorAdminResponse~
        +approve(String vendorId) Mono~VendorAdminResponse~
        +reject(String vendorId, VendorStatusReasonRequest request) Mono~VendorAdminResponse~
        +suspend(String vendorId, VendorStatusReasonRequest request) Mono~VendorAdminResponse~
        +reactivate(String vendorId) Mono~VendorAdminResponse~
    }
    note for AdminVendorController "Per-method PreAuthorize hasAuthority:\nlist, getById = vendors:read\napprove, reject, suspend, reactivate = vendors:manage"
    class InternalVendorController {
        <<RestController>>
        +getByUserId(String userId) Mono~VendorSummaryResponse~
        +batch(VendorBatchRequest request) Flux~VendorSummaryResponse~
    }

    class VendorService {
        <<Service>>
        +listApproved(String search, Pageable pageable) Mono~PageResponse~VendorPublicResponse~~
        +getApproved(String vendorId) Mono~VendorPublicResponse~
        +apply(CurrentUser user, ApplyVendorRequest request) Mono~VendorResponse~
        +getMine(CurrentUser user) Mono~VendorResponse~
        +updateMine(CurrentUser user, UpdateVendorProfileRequest request) Mono~VendorResponse~
        +findByUserId(String userId) Mono~VendorSummaryResponse~
        +findByIds(List~String~ vendorIds) Flux~VendorSummaryResponse~
        -ensureStoreNameFree(String storeName, String slug, String excludeId) Mono~Void~
        -mapDuplicateKey(Throwable error) Throwable
    }
    class VendorAdminService {
        <<Service>>
        +list(VendorStatus status, String search, Pageable pageable) Mono~PageResponse~VendorAdminResponse~~
        +get(String vendorId) Mono~VendorAdminResponse~
        +approve(String vendorId, CurrentUser admin) Mono~VendorAdminResponse~
        +reject(String vendorId, String reason, CurrentUser admin) Mono~VendorAdminResponse~
        +suspend(String vendorId, String reason, CurrentUser admin) Mono~VendorAdminResponse~
        +reactivate(String vendorId, CurrentUser admin) Mono~VendorAdminResponse~
        -loadForTransition(String vendorId, VendorStatus target) Mono~Vendor~
        -commitTransition(Vendor vendor, VendorStatus target, String reason, String actorId) Mono~Vendor~
    }
    class VendorNotifier {
        <<Component>>
        +applicationReceived(Vendor vendor) void
        +approved(Vendor vendor) void
        +rejected(Vendor vendor) void
        +suspended(Vendor vendor) void
        +reactivated(Vendor vendor) void
    }
    class SlugGenerator {
        <<Component>>
        +slugify(String storeName) String
    }

    class VendorRepository {
        <<interface>>
        +findByUserId(String userId) Mono~Vendor~
        +findByIdAndStatus(String id, VendorStatus status) Mono~Vendor~
        +existsByStoreNameOrSlug(String storeName, String slug) Mono~Boolean~
        +existsByStoreNameOrSlugAndIdNot(String storeName, String slug, String id) Mono~Boolean~
        +findAllById(Iterable~String~ ids) Flux~Vendor~
        +save(Vendor vendor) Mono~Vendor~
    }
    class VendorSearchRepository {
        <<Repository>>
        +search(VendorStatus status, String term, Pageable pageable) Flux~Vendor~
        +count(VendorStatus status, String term) Mono~Long~
    }
    class VendorStatusHistoryRepository {
        <<interface>>
        +findByVendorIdOrderByCreatedAtAsc(String vendorId) Flux~VendorStatusHistory~
        +save(VendorStatusHistory history) Mono~VendorStatusHistory~
    }

    class UserClient {
        <<Component>>
        +grantVendorRole(String userId) Mono~UserSummaryDto~
    }
    class ProductClient {
        <<Component>>
        +setVendorVisibility(String vendorId, boolean vendorActive) Mono~VisibilityUpdateResultDto~
    }
    class NotificationClient {
        <<Component>>
        +send(NotificationRequestDto request) Mono~Void~
    }
    class TransactionalOperator {
        <<Spring>>
        +transactional(Mono~T~ mono) Mono~T~
    }
    class CurrentUserResolver {
        <<shopmcp-common>>
        +current() Mono~CurrentUser~
    }

    VendorController --> VendorService
    VendorController --> CurrentUserResolver
    AdminVendorController --> VendorAdminService
    AdminVendorController --> CurrentUserResolver
    InternalVendorController --> VendorService

    VendorService --> VendorRepository
    VendorService --> VendorSearchRepository
    VendorService --> VendorStatusHistoryRepository
    VendorService --> SlugGenerator
    VendorService --> VendorNotifier
    VendorService --> TransactionalOperator

    VendorAdminService --> VendorRepository
    VendorAdminService --> VendorSearchRepository
    VendorAdminService --> VendorStatusHistoryRepository
    VendorAdminService --> UserClient
    VendorAdminService --> ProductClient
    VendorAdminService --> VendorNotifier
    VendorAdminService --> TransactionalOperator

    VendorNotifier --> NotificationClient
```

> `VendorRepository` and `VendorStatusHistoryRepository` extend `R2dbcRepository<…, String>`. `existsByStoreNameOrSlug…` are custom `@Query` methods (see §4). `VendorSearchRepository` is a concrete class using `R2dbcEntityTemplate` + `Criteria` because its `WHERE` clause is dynamic.
>
> **Method security on `AdminVendorController`** (no class-level role check; see [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list)):
>
> | Method | Annotation |
> |---|---|
> | `list`, `getById` | `@PreAuthorize("hasAuthority('vendors:read')")` |
> | `approve`, `reject`, `suspend`, `reactivate` | `@PreAuthorize("hasAuthority('vendors:manage')")` |
>
> `SecurityConfig` keeps `/api/v1/admin/**` at `.authenticated()`; the annotation is the source of truth. `updateMine` on `VendorController` keeps `@PreAuthorize("hasRole('VENDOR')")`.
>
> `VendorAdminService` uses `TransactionalOperator` explicitly instead of `@Transactional` so that the HTTP call to user-/product-service is **visibly outside** the transaction and there is no self‑invocation proxy trap.

### 1.2 Entities, DTOs and exceptions

```mermaid
classDiagram
    direction LR

    class BaseEntity {
        <<abstract>>
        -String id
        -Instant createdAt
        -Instant updatedAt
        -boolean isNew
        #markNew() void
        +isNew() boolean
    }
    class Vendor {
        -String userId
        -String storeName
        -String slug
        -String description
        -String businessEmail
        -String businessPhone
        -String gstin
        -String pickupLine1
        -String pickupLine2
        -String pickupCity
        -String pickupState
        -String pickupPostalCode
        -String pickupCountry
        -VendorStatus status
        -String rejectionReason
        -String suspensionReason
        -Instant approvedAt
        -String approvedBy
        -Long version
        +newApplication(String userId)$ Vendor
    }
    class VendorStatusHistory {
        -String id
        -String vendorId
        -VendorStatus fromStatus
        -VendorStatus toStatus
        -String reason
        -String changedBy
        -Instant createdAt
        +of(String vendorId, VendorStatus from, VendorStatus to, String reason, String changedBy)$ VendorStatusHistory
    }
    class VendorStatus {
        <<enumeration>>
        PENDING
        APPROVED
        REJECTED
        SUSPENDED
        +canTransitionTo(VendorStatus target) boolean
    }
    BaseEntity <|-- Vendor
    Vendor --> VendorStatus
    Vendor "1" --> "0..*" VendorStatusHistory : vendorId

    class ApplyVendorRequest {
        <<record>>
        String storeName
        String description
        String businessEmail
        String businessPhone
        String gstin
        PickupAddressRequest pickupAddress
    }
    class UpdateVendorProfileRequest {
        <<record>>
        String storeName
        String description
        String businessEmail
        String businessPhone
        PickupAddressRequest pickupAddress
    }
    class PickupAddressRequest {
        <<record>>
        String line1
        String line2
        String city
        String state
        String postalCode
    }
    class VendorStatusReasonRequest {
        <<record>>
        String reason
    }
    class VendorBatchRequest {
        <<record>>
        List~String~ vendorIds
    }
    ApplyVendorRequest --> PickupAddressRequest
    UpdateVendorProfileRequest --> PickupAddressRequest

    class VendorPublicResponse {
        <<record>>
        String id
        String storeName
        String slug
        String description
        String city
        String state
        BigDecimal ratingAverage
        int ratingCount
        Instant memberSince
    }
    class VendorResponse {
        <<record>>
        String id
        String userId
        String storeName
        String slug
        String description
        String businessEmail
        String businessPhone
        String gstin
        PickupAddressResponse pickupAddress
        VendorStatus status
        String rejectionReason
        String suspensionReason
        Instant approvedAt
        Instant createdAt
        Instant updatedAt
    }
    class VendorAdminResponse {
        <<record>>
        same fields as VendorResponse
        String approvedBy
        List~VendorStatusHistoryResponse~ statusHistory
    }
    class VendorSummaryResponse {
        <<record>>
        String id
        String userId
        String storeName
        VendorStatus status
    }
    class VendorMapper {
        <<Component>>
        +toPublic(Vendor v)$ VendorPublicResponse
        +toOwner(Vendor v)$ VendorResponse
        +toAdmin(Vendor v, List~VendorStatusHistory~ history)$ VendorAdminResponse
        +toSummary(Vendor v)$ VendorSummaryResponse
        +applyApplication(Vendor v, ApplyVendorRequest r, String slug)$ void
        +applyProfileUpdate(Vendor v, UpdateVendorProfileRequest r, String slug)$ void
    }
    VendorMapper ..> Vendor
    VendorMapper ..> VendorPublicResponse
    VendorMapper ..> VendorResponse
    VendorMapper ..> VendorAdminResponse
    VendorMapper ..> VendorSummaryResponse

    class ShopException {
        <<shopmcp-common>>
        -String code
        -HttpStatus status
    }
    class VendorNotFoundException
    class VendorApplicationExistsException
    class StoreNameTakenException
    class InvalidVendorStateException
    class VendorNotActiveException
    class LinkedUserNotFoundException
    ShopException <|-- VendorNotFoundException
    ShopException <|-- VendorApplicationExistsException
    ShopException <|-- StoreNameTakenException
    ShopException <|-- InvalidVendorStateException
    ShopException <|-- VendorNotActiveException
    ShopException <|-- LinkedUserNotFoundException
```

## 2. DTO catalog

All DTOs are Java **records**. Request records normalise input in their compact constructor (trim, upper‑case GSTIN), which runs during JSON deserialisation, **before** Bean Validation.

### 2.1 Request DTOs (`dto/request`)

**`ApplyVendorRequest`**

| Field | Type | Validation | Notes |
|---|---|---|---|
| `storeName` | `String` | `@NotBlank @Size(min = 3, max = 100) @Pattern(regexp = "^[\\p{L}0-9][\\p{L}0-9 &'.,-]*$")` | Trimmed, inner whitespace collapsed |
| `description` | `String` | `@Size(max = 1000)` | Optional |
| `businessEmail` | `String` | `@NotBlank @Email @Size(max = 254)` | Lower‑cased |
| `businessPhone` | `String` | `@NotBlank @Pattern(regexp = "^\\+91[6-9][0-9]{9}$")` | Indian mobile in E.164 |
| `gstin` | `String` | `@NotBlank @Pattern(regexp = "^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$")` | Trimmed + upper‑cased first |
| `pickupAddress` | `PickupAddressRequest` | `@NotNull @Valid` | |

```java
public record ApplyVendorRequest(
        @NotBlank @Size(min = 3, max = 100)
        @Pattern(regexp = "^[\\p{L}0-9][\\p{L}0-9 &'.,-]*$", message = "contains unsupported characters")
        String storeName,
        @Size(max = 1000) String description,
        @NotBlank @Email @Size(max = 254) String businessEmail,
        @NotBlank @Pattern(regexp = "^\\+91[6-9][0-9]{9}$", message = "must be +91 followed by a 10-digit mobile number")
        String businessPhone,
        @NotBlank @Pattern(regexp = "^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$", message = "must be a valid 15-character GSTIN")
        String gstin,
        @NotNull @Valid PickupAddressRequest pickupAddress) {

    public ApplyVendorRequest {
        storeName = storeName == null ? null : storeName.trim().replaceAll("\\s+", " ");
        businessEmail = businessEmail == null ? null : businessEmail.trim().toLowerCase(Locale.ROOT);
        gstin = gstin == null ? null : gstin.trim().toUpperCase(Locale.ROOT);
    }
}
```

**`UpdateVendorProfileRequest`** (full replacement of the editable fields; GSTIN is **not** editable after application)

| Field | Type | Validation |
|---|---|---|
| `storeName` | `String` | same as apply |
| `description` | `String` | `@Size(max = 1000)` |
| `businessEmail` | `String` | `@NotBlank @Email @Size(max = 254)` |
| `businessPhone` | `String` | `@NotBlank @Pattern(regexp = "^\\+91[6-9][0-9]{9}$")` |
| `pickupAddress` | `PickupAddressRequest` | `@NotNull @Valid` |

**`PickupAddressRequest`**

| Field | Type | Validation |
|---|---|---|
| `line1` | `String` | `@NotBlank @Size(max = 120)` |
| `line2` | `String` | `@Size(max = 120)` |
| `city` | `String` | `@NotBlank @Size(max = 60)` |
| `state` | `String` | `@NotBlank @Size(max = 60)` |
| `postalCode` | `String` | `@NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$")` |

No `country` field: it is always `IN` (mass‑assignment rule).

**`VendorStatusReasonRequest`** (reject and suspend)

| Field | Type | Validation |
|---|---|---|
| `reason` | `String` | `@NotBlank @Size(min = 5, max = 500)` (trimmed) |

**`VendorBatchRequest`** (internal)

| Field | Type | Validation |
|---|---|---|
| `vendorIds` | `List<String>` | `@NotNull @Size(min = 1, max = 100)`, each element `@NotBlank @Pattern(UUID regex)` |

### 2.2 Response DTOs (`dto/response`)

| Record | Fields | Used by |
|---|---|---|
| `VendorPublicResponse` | `id, storeName, slug, description, city, state, ratingAverage, ratingCount, memberSince` | Public list/detail. `ratingAverage = 0.0`, `ratingCount = 0` until reviews exist. `memberSince = approvedAt` |
| `VendorResponse` | `id, userId, storeName, slug, description, businessEmail, businessPhone, gstin, pickupAddress, status, rejectionReason, suspensionReason, approvedAt, createdAt, updatedAt` | Owner: apply, `GET/PUT /vendors/me` |
| `VendorAdminResponse` | all `VendorResponse` fields + `approvedBy`, `statusHistory` | Admin. `statusHistory` only on detail and action responses (omitted in lists) |
| `VendorStatusHistoryResponse` | `fromStatus, toStatus, reason, changedBy, createdAt` | Inside `VendorAdminResponse` |
| `PickupAddressResponse` | `line1, line2, city, state, postalCode, country` | Inside owner/admin responses |
| `VendorSummaryResponse` | `id, userId, storeName, status` | Internal (matches the contract's `VendorSummaryDto`) |
| `PageResponse<T>` | from `shopmcp-common` | Paginated lists |

### 2.3 Client DTOs (`client/dto`)

| Record | Fields | Remote endpoint |
|---|---|---|
| `RoleChangeRequestDto` | `role` (`"VENDOR"`), `action` (`"GRANT"` / `"REVOKE"`) | user-service `POST /internal/v1/users/{userId}/roles` |
| `UserSummaryDto` | `id, email, firstName, lastName, phone, status, roles` | user-service response |
| `VendorVisibilityRequestDto` | `vendorActive` (boolean) | product-service `PATCH /internal/v1/products/by-vendor/{vendorId}/visibility` |
| `VisibilityUpdateResultDto` | `updatedCount` (int) | product-service response |
| `NotificationRequestDto` | `recipientType, recipientId, type, title, message, channels, referenceType, referenceId` | notification-service `POST /internal/v1/notifications` |

## 3. Exceptions

All extend `ShopException` (common). `GlobalExceptionHandler` turns them into RFC 9457 Problem Details.

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `VendorNotFoundException` | `VENDOR_NOT_FOUND` | 404 | Unknown id, non‑approved id on a public endpoint, user without a vendor row (`/me`, `by-user`) |
| `VendorApplicationExistsException` | `VENDOR_APPLICATION_EXISTS` | 409 | Apply while status is `PENDING`, `APPROVED` or `SUSPENDED`, or a concurrent insert hits `uk_vendors_user_id` |
| `StoreNameTakenException` | `STORE_NAME_TAKEN` | 409 | Store name or derived slug already used by another vendor |
| `InvalidVendorStateException` | `INVALID_VENDOR_STATE` | 409 | Transition not allowed by `VendorStatus.canTransitionTo`, or optimistic‑lock conflict |
| `VendorNotActiveException` | `VENDOR_NOT_ACTIVE` | 403 | `PUT /vendors/me` while not `APPROVED` |
| `LinkedUserNotFoundException` | `USER_NOT_FOUND` | 404 | user-service returns 404 while granting `VENDOR` on approve |
| `DownstreamUnavailableException` (common) | `DOWNSTREAM_UNAVAILABLE` | 503 | user-/product-service down, 5xx, or circuit open |
| `DownstreamTimeoutException` (common) | `DOWNSTREAM_TIMEOUT` | 504 | user-/product-service did not answer within 2 s (after retries) |
| Bean Validation (common) | `VALIDATION_FAILED` | 400 | Invalid request body or parameters |

Framework exceptions mapped by the service:

| Source exception | Mapped to |
|---|---|
| `DuplicateKeyException` naming `uk_vendors_user_id` | `VendorApplicationExistsException` |
| `DuplicateKeyException` naming `uk_vendors_store_name` or `uk_vendors_slug` | `StoreNameTakenException` |
| `OptimisticLockingFailureException` | `InvalidVendorStateException` ("vendor was modified concurrently, reload and retry") |

## 4. Repository notes

```java
public interface VendorRepository extends R2dbcRepository<Vendor, String> {
    Mono<Vendor> findByUserId(String userId);
    Mono<Vendor> findByIdAndStatus(String id, VendorStatus status);

    @Query("SELECT COUNT(*) > 0 FROM vendors WHERE store_name = :storeName OR slug = :slug")
    Mono<Boolean> existsByStoreNameOrSlug(String storeName, String slug);

    @Query("SELECT COUNT(*) > 0 FROM vendors WHERE (store_name = :storeName OR slug = :slug) AND id <> :id")
    Mono<Boolean> existsByStoreNameOrSlugAndIdNot(String storeName, String slug, String id);
}
```

`VendorSearchRepository` builds `Criteria.where("status").is(status)` (only when a status is given) and `.and("store_name").like("%" + escaped + "%")` (only when a search term is given), then runs `template.select(Query.query(criteria).with(pageable), Vendor.class)` and `template.count(...)`. The service zips both into `PageResponse`. Sort properties are whitelisted in the controller (`createdAt`, `storeName`) and translated to column names.

## 5. Mapper responsibilities

`VendorMapper` (static methods, no Spring dependencies, unit‑testable):

| Method | Responsibility |
|---|---|
| `toPublic(Vendor)` | Only public fields. Drops email, phone, GSTIN and street lines. Adds the rating placeholder and `memberSince = approvedAt` |
| `toOwner(Vendor)` | Full owner view, assembles `PickupAddressResponse` from the flat `pickup_*` columns |
| `toAdmin(Vendor, List<VendorStatusHistory>)` | Owner view + `approvedBy` + history (pass an empty list for list pages, mapped to `null` so it's omitted) |
| `toSummary(Vendor)` | Internal summary (`id, userId, storeName, status`) |
| `applyApplication(Vendor, ApplyVendorRequest, slug)` | Copies applicant fields onto a new or re‑applying row. Sets `pickupCountry = "IN"`, clears `rejectionReason` |
| `applyProfileUpdate(Vendor, UpdateVendorProfileRequest, slug)` | Copies editable fields only. Never touches `status`, `gstin`, `userId`, audit fields |
