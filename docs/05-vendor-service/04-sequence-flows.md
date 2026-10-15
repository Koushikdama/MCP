# 05.4 — Vendor Service: Sequence Flows

Participants used below: `GW` = api-gateway, `VS` = vendor-service, `DB` = vendor_db, `US` = user-service, `PS` = product-service, `NS` = notification-service. Every internal call carries `X-Internal-Token` and `X-Correlation-Id` (and `X-User-Id` = the acting user).

## 1. Vendor status state machine

```mermaid
stateDiagram-v2
    [*] --> PENDING : apply
    PENDING --> APPROVED : approve (grant VENDOR role first)
    PENDING --> REJECTED : reject (reason required)
    REJECTED --> PENDING : re-apply (same row, history kept)
    APPROVED --> SUSPENDED : suspend (reason required, products hidden first)
    SUSPENDED --> APPROVED : reactivate (products shown first)

    note right of REJECTED
        Not public. User sees rejectionReason
        on GET /vendors/me and may re-apply.
    end note
    note right of SUSPENDED
        VENDOR role is kept.
        Other services block via status
        so the effect is immediate.
    end note
```

| From | Action | To | Remote side effect (runs **before** the DB transaction) | Notification (after commit) |
|---|---|---|---|---|
| — | apply | `PENDING` | — | `VENDOR_APPLICATION_RECEIVED` → `ADMINS` |
| `REJECTED` | apply | `PENDING` | — | `VENDOR_APPLICATION_RECEIVED` → `ADMINS` |
| `PENDING` | approve | `APPROVED` | user-service grant `VENDOR` | `VENDOR_APPROVED` → owner |
| `PENDING` | reject | `REJECTED` | — | `VENDOR_REJECTED` → owner |
| `APPROVED` | suspend | `SUSPENDED` | product-service `vendorActive=false` | `VENDOR_SUSPENDED` → owner |
| `SUSPENDED` | reactivate | `APPROVED` | product-service `vendorActive=true` | `VENDOR_APPROVED` → owner |

Any other combination → `409 INVALID_VENDOR_STATE`, checked **before** any remote call.

---

## 2. Apply / re‑apply

```mermaid
sequenceDiagram
    autonumber
    actor U as User (role USER)
    participant GW as api-gateway
    participant VS as vendor-service
    participant DB as vendor_db
    participant NS as notification-service

    U->>GW: POST /api/v1/vendors/apply {storeName, gstin, ...} (JWT)
    GW->>VS: forward (JWT relayed)
    VS->>VS: validate JWT, Bean Validation (GSTIN, phone, PIN)
    alt validation fails
        VS-->>U: 400 VALIDATION_FAILED (errors[])
    end
    VS->>DB: SELECT * FROM vendors WHERE user_id = :sub
    alt row exists with PENDING / APPROVED / SUSPENDED
        VS-->>U: 409 VENDOR_APPLICATION_EXISTS
    else no row, or row is REJECTED
        VS->>VS: slug = slugify(storeName)
        VS->>DB: store_name or slug used by another row?
        alt name or slug taken
            VS-->>U: 409 STORE_NAME_TAKEN
        else free
            rect rgb(232, 242, 255)
                Note over VS,DB: one transaction (TransactionalOperator)
                VS->>DB: INSERT vendors (PENDING) or UPDATE vendors SET status=PENDING, rejection_reason=NULL WHERE id=? AND version=?
                VS->>DB: INSERT vendor_status_history (null or REJECTED → PENDING, changed_by = sub)
            end
            alt duplicate key or version conflict (parallel request won)
                VS-->>U: 409 VENDOR_APPLICATION_EXISTS or STORE_NAME_TAKEN
            else committed
                VS--)NS: POST /internal/v1/notifications {ADMINS, VENDOR_APPLICATION_RECEIVED, IN_APP}
                Note right of NS: fire-and-forget, failure only logged
                VS-->>U: 201 Created, Location /api/v1/vendors/me, VendorResponse (PENDING)
            end
        end
    end
```

**Notes**
- The unique key `uk_vendors_user_id` is the real guard against duplicate applications. The `SELECT` before it only produces a friendlier error. Concurrent inserts lose with `DuplicateKeyException`, mapped by constraint name.
- Re‑application reuses the row (same `vendorId`), so history stays in one place and products/orders never reference a stale id.
- The notification is subscribed on a separate chain with `onErrorResume(log)` after the transaction commits. A notification-service outage never fails the apply.
- Admins are addressed with `recipientType: ADMINS`. notification-service resolves them through user-service, so vendor-service doesn't need to know who the admins are.

---

## 3. Approve vendor

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant GW as api-gateway
    participant VS as vendor-service
    participant DB as vendor_db
    participant US as user-service
    participant NS as notification-service

    A->>GW: POST /api/v1/admin/vendors/{vendorId}/approve (JWT, permissions include vendors:manage)
    GW->>GW: /admin/** needs ROLE_ADMIN or at least one permission - ok
    GW->>VS: forward
    VS->>VS: PreAuthorize hasAuthority vendors:manage (missing → 403 FORBIDDEN)
    VS->>DB: SELECT * FROM vendors WHERE id = :vendorId
    alt not found
        VS-->>A: 404 VENDOR_NOT_FOUND
    else status is not PENDING
        VS-->>A: 409 INVALID_VENDOR_STATE (no remote call made)
    else PENDING
        Note over VS,US: Step 1 - remote call, OUTSIDE any DB transaction
        VS->>US: POST /internal/v1/users/{userId}/roles {"role":"VENDOR","action":"GRANT"}
        alt user-service timeout or 5xx (after 2 retries) or circuit open
            US-->>VS: error
            VS-->>A: 503 DOWNSTREAM_UNAVAILABLE or 504 DOWNSTREAM_TIMEOUT
            Note over VS,DB: Vendor still PENDING. Admin can simply retry.
        else user unknown
            US-->>VS: 404 USER_NOT_FOUND
            VS-->>A: 404 USER_NOT_FOUND
        else role granted (or already had it)
            US-->>VS: 200 UserSummaryDto roles [USER, VENDOR]
            Note over VS,DB: Step 2 - local transaction
            rect rgb(232, 242, 255)
                VS->>DB: UPDATE vendors SET status=APPROVED, approved_at, approved_by, version=version+1 WHERE id=? AND version=?
                VS->>DB: INSERT vendor_status_history (PENDING → APPROVED)
            end
            alt DB update fails (version conflict or DB error)
                VS-->>A: 409 INVALID_VENDOR_STATE or 500
                Note over US,DB: User has VENDOR role but vendor is PENDING. Harmless, see notes. Retry approve converges.
            else committed
                VS--)NS: POST /internal/v1/notifications {USER userId, VENDOR_APPROVED, IN_APP+EMAIL}
                VS-->>A: 200 VendorAdminResponse (APPROVED + statusHistory)
            end
        end
    end
```

**Notes**
- **Who can do this:** "Admin" in §3–§6 means any caller whose token holds `vendors:manage`: system `ADMIN` (holds every permission) or a custom role such as `VENDOR_MANAGER`. The check is `@PreAuthorize("hasAuthority('vendors:manage')")` on the method, see [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md). `approvedBy` / `changedBy` record that caller's user id.
- **Why grant first and never inside the transaction:** an HTTP call inside a DB transaction holds a pooled connection and row locks for as long as the remote call takes (up to 2 s × retries), and a remote side effect can't be rolled back by the DB anyway. So we call first, then commit locally.
- **Failure between grant and commit is harmless:** product, inventory and order services resolve the vendor with `GET /internal/v1/vendors/by-user/{userId}` and require `status == APPROVED`. A `VENDOR` role on a `PENDING` vendor unlocks nothing.
- **Re‑running approve is safe:** the status is still `PENDING`, so the state check passes again. user-service treats a duplicate `GRANT` as a no‑op and returns 200.
- Retries: the grant is idempotent, so `UserClient` retries up to 2× (backoff from 200 ms) on connect errors, timeouts and 503. It never retries other 4xx.
- Optimistic locking (`version`) makes two admins approving at once safe: the loser gets `409 INVALID_VENDOR_STATE`.
- The new role reaches the vendor's JWT on their **next refresh** (≤ 15 min, or immediately if the client refreshes). The MCP chat client refreshes automatically after a `FORBIDDEN` right after approval.

---

## 4. Reject vendor

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant VS as vendor-service
    participant DB as vendor_db
    participant NS as notification-service

    A->>VS: POST /api/v1/admin/vendors/{vendorId}/reject {"reason": "..."} (via gateway)
    VS->>VS: PreAuthorize hasAuthority vendors:manage (missing → 403 FORBIDDEN)
    VS->>VS: validate reason (5 to 500 chars)
    alt reason missing or invalid
        VS-->>A: 400 VALIDATION_FAILED
    else valid
        VS->>DB: SELECT vendor by id
        alt not found
            VS-->>A: 404 VENDOR_NOT_FOUND
        else status is not PENDING
            VS-->>A: 409 INVALID_VENDOR_STATE
        else PENDING
            rect rgb(232, 242, 255)
                VS->>DB: UPDATE vendors SET status=REJECTED, rejection_reason=? WHERE id=? AND version=?
                VS->>DB: INSERT vendor_status_history (PENDING → REJECTED, reason)
            end
            VS--)NS: POST /internal/v1/notifications {USER, VENDOR_REJECTED, reason in message}
            VS-->>A: 200 VendorAdminResponse (REJECTED)
        end
    end
```

**Notes**
- No remote call: the user never received the `VENDOR` role, so there is nothing to revoke.
- The applicant sees `rejectionReason` on `GET /api/v1/vendors/me` and can fix the problem and re‑apply (§2).

---

## 5. Suspend vendor

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant VS as vendor-service
    participant DB as vendor_db
    participant PS as product-service
    participant NS as notification-service

    A->>VS: POST /api/v1/admin/vendors/{vendorId}/suspend {"reason": "..."} (via gateway)
    VS->>VS: PreAuthorize hasAuthority vendors:manage (missing → 403 FORBIDDEN)
    VS->>DB: SELECT vendor by id
    alt not found
        VS-->>A: 404 VENDOR_NOT_FOUND
    else status is not APPROVED
        VS-->>A: 409 INVALID_VENDOR_STATE
    else APPROVED
        Note over VS,PS: Step 1 - hide products (idempotent, outside TX)
        VS->>PS: PATCH /internal/v1/products/by-vendor/{vendorId}/visibility {"vendorActive": false}
        alt product-service down or timed out (after 2 retries)
            PS-->>VS: error
            VS-->>A: 503 DOWNSTREAM_UNAVAILABLE or 504 DOWNSTREAM_TIMEOUT
            Note over VS,DB: Vendor still APPROVED, products unchanged. Admin retries.
        else hidden
            PS-->>VS: 200 {"updatedCount": 12}
            rect rgb(232, 242, 255)
                VS->>DB: UPDATE vendors SET status=SUSPENDED, suspension_reason=? WHERE id=? AND version=?
                VS->>DB: INSERT vendor_status_history (APPROVED → SUSPENDED, reason)
            end
            alt DB update fails
                VS-->>A: 409 INVALID_VENDOR_STATE or 500
                Note over PS,DB: Products hidden, vendor APPROVED. Matches admin intent. Retry suspend converges.
            else committed
                VS--)NS: POST /internal/v1/notifications {USER, VENDOR_SUSPENDED, reason}
                VS-->>A: 200 VendorAdminResponse (SUSPENDED)
            end
        end
    end
```

**Notes**
- The `VENDOR` role is **kept**. Role changes only take effect on the next token refresh, while a status check takes effect on the very next request. product-, inventory- and order-service vendor endpoints answer `403 VENDOR_NOT_ACTIVE` for a suspended vendor.
- Hiding products sets `vendor_active = false` on every product of the vendor in product-service, so they disappear from public search and become non‑purchasable (`purchasable = false` in `ProductSnapshotDto`). Existing confirmed orders are not touched in this phase.
- The visibility call is idempotent (it sets a flag), so retrying it, or re‑running the whole suspend, is safe.

---

## 6. Reactivate vendor

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant VS as vendor-service
    participant DB as vendor_db
    participant PS as product-service
    participant NS as notification-service

    A->>VS: POST /api/v1/admin/vendors/{vendorId}/reactivate (via gateway)
    VS->>VS: PreAuthorize hasAuthority vendors:manage (missing → 403 FORBIDDEN)
    VS->>DB: SELECT vendor by id
    alt not found
        VS-->>A: 404 VENDOR_NOT_FOUND
    else status is not SUSPENDED
        VS-->>A: 409 INVALID_VENDOR_STATE
    else SUSPENDED
        VS->>PS: PATCH /internal/v1/products/by-vendor/{vendorId}/visibility {"vendorActive": true}
        alt product-service error
            VS-->>A: 503 DOWNSTREAM_UNAVAILABLE or 504 DOWNSTREAM_TIMEOUT
            Note over VS,DB: Vendor still SUSPENDED. Admin retries.
        else shown
            PS-->>VS: 200 {"updatedCount": 12}
            rect rgb(232, 242, 255)
                VS->>DB: UPDATE vendors SET status=APPROVED, suspension_reason=NULL WHERE id=? AND version=?
                VS->>DB: INSERT vendor_status_history (SUSPENDED → APPROVED)
            end
            alt DB update fails
                VS-->>A: 409 INVALID_VENDOR_STATE or 500
                Note over PS,DB: Products visible, vendor SUSPENDED. Admin intended reactivation. Retry converges.
            else committed
                VS--)NS: POST /internal/v1/notifications {USER, VENDOR_APPROVED, "Your store is active again"}
                VS-->>A: 200 VendorAdminResponse (APPROVED)
            end
        end
    end
```

**Notes**
- Same "remote first, then local" rule as approve and suspend. In every case a crash between the two steps leaves the system closer to what the admin asked for, and the same action can be repeated because the local status hasn't changed yet.
- Products that the vendor had set `INACTIVE` themselves stay inactive. product-service only flips the vendor flag, and public visibility is `status == ACTIVE && vendorActive`.

---

## 7. Update my store profile

```mermaid
sequenceDiagram
    autonumber
    actor V as Vendor
    participant GW as api-gateway
    participant VS as vendor-service
    participant DB as vendor_db

    V->>GW: PUT /api/v1/vendors/me {storeName, description, ...} (JWT)
    GW->>VS: forward
    VS->>VS: Bean Validation
    alt token has no VENDOR role (e.g. approved but not refreshed yet)
        VS-->>V: 403 FORBIDDEN
    else VENDOR role
        VS->>DB: SELECT * FROM vendors WHERE user_id = :sub
        alt no row
            VS-->>V: 404 VENDOR_NOT_FOUND
        else status is not APPROVED (e.g. SUSPENDED)
            VS-->>V: 403 VENDOR_NOT_ACTIVE
        else APPROVED
            opt storeName changed
                VS->>VS: new slug
                VS->>DB: name or slug used by another vendor (id <> mine)?
                alt taken
                    VS-->>V: 409 STORE_NAME_TAKEN
                end
            end
            VS->>DB: UPDATE vendors SET ... WHERE id=? AND version=?
            alt version conflict (admin changed the vendor meanwhile)
                VS-->>V: 409 INVALID_VENDOR_STATE
            else updated
                VS-->>V: 200 VendorResponse
            end
        end
    end
```

**Notes**
- Ownership comes from the JWT `sub`. There is no `vendorId` in the path, so BOLA is impossible.
- No history row is written because the status doesn't change. `updated_at` records the edit.
- product-service fetches store names live through `POST /internal/v1/vendors/batch`, so a rename shows up in product listings without any extra call.

---

## 8. How other services enforce vendor status (by‑user lookup)

Example: a suspended vendor tries to create a product.

```mermaid
sequenceDiagram
    autonumber
    actor V as Vendor (JWT still has VENDOR)
    participant PS as product-service
    participant VS as vendor-service
    participant DB as vendor_db

    V->>PS: POST /api/v1/vendor/products (via gateway, JWT)
    PS->>PS: hasRole VENDOR, passes
    PS->>PS: cache lookup userId → VendorSummary (TTL 60 s)
    alt cache miss
        PS->>VS: GET /internal/v1/vendors/by-user/{userId} (X-Internal-Token)
        VS->>DB: SELECT * FROM vendors WHERE user_id = ?
        alt no row
            VS-->>PS: 404 VENDOR_NOT_FOUND
            PS-->>V: 403 VENDOR_NOT_ACTIVE
        else found
            VS-->>PS: 200 {id, userId, storeName, status SUSPENDED}
        end
    end
    alt status is APPROVED
        PS->>PS: create product with vendorId
        PS-->>V: 201 ProductResponse
    else PENDING, REJECTED or SUSPENDED
        PS-->>V: 403 VENDOR_NOT_ACTIVE
    end
```

**Notes**
- This is why vendor-service can keep the `VENDOR` role on suspension and why a role grant without an `APPROVED` status is harmless.
- The 60 s cache in callers means a suspension takes up to 60 s to block vendor writes. Product visibility is switched immediately by the suspend flow itself.
- `by-user` is a GET and idempotent, so callers retry it (max 2) and protect it with a `vendor` circuit breaker.

---

## 9. Internal batch lookup (notification-service resolving a vendor recipient)

```mermaid
sequenceDiagram
    autonumber
    participant NS as notification-service
    participant VS as vendor-service
    participant DB as vendor_db

    NS->>VS: POST /internal/v1/vendors/batch {"vendorIds": [v1, v2]} (X-Internal-Token)
    alt token missing or wrong
        VS-->>NS: 401 INVALID_INTERNAL_TOKEN
    else more than 100 ids or bad UUID
        VS-->>NS: 400 VALIDATION_FAILED
    else valid
        VS->>DB: SELECT * FROM vendors WHERE id IN (v1, v2)
        DB-->>VS: rows found (unknown ids simply missing)
        VS-->>NS: 200 [VendorSummaryDto, ...]
    end
```

**Notes**
- Unknown ids are omitted, never an error, so a caller with one stale id still gets the rest.
- The call is read‑only, so notification-service may retry it.
- vendor-service itself never sends `recipientType: VENDOR` (it uses `USER` with the known `userId`), so this lookup never forms a vendor → notification → vendor loop.
