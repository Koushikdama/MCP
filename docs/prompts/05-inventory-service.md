# 05 — inventory-service Prompt

```text
Build inventory-service (phase P4). Add it to the root pom.

Read fully: docs/07-inventory-service/* and inventory rows of docs/01-cross-cutting/03-inter-service-communication.md.

Implement exactly:
- Flyway from the ER doc (inventory_items, stock_reservations, reservation_items, stock_movements).
- Internal: create, availability batch, reservations (create idempotent by orderId, commit, release), returns.
- Reservation algorithm: ONE transaction. Read availability to build unavailableItems. Then, items sorted by productId,
  run conditional UPDATE ... WHERE available_quantity >= :q via DatabaseClient and check rowsUpdated. 0 rows → throw →
  full rollback → 409 INSUFFICIENT_STOCK with unavailableItems. Write RESERVE movements.
- Commit / release / returns with movements and idempotency exactly as documented.
- ReservationExpiryJob (every 60 s, 5-minute grace, batch 100, each reservation in its own transaction).
- Vendor endpoints (vendor resolved via vendor-service by-user, APPROVED required, filtered by vendor_id),
  admin endpoints, low-stock notification once per threshold crossing.

Tests (Testcontainers MySQL): two concurrent reservations for the last unit → exactly one succeeds; all-or-nothing
rollback when the 2nd item is short; idempotent reserve replay; commit after release → 409 RESERVATION_NOT_ACTIVE;
expiry job releases stock; vendor cannot restock another vendor's product (404).
```
