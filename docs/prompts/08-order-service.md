# 08 — order-service Prompt

```text
Build order-service (phase P7), the orchestrator. Add it to the root pom.

Read fully: docs/09-order-service/* (especially 04-sequence-flows.md and the compensation matrix),
docs/01-cross-cutting/01-api-conventions.md §6.1 (state machine) and §7 (idempotency), and
docs/01-cross-cutting/03-inter-service-communication.md §5 (all clients you call).

Implement exactly:
- Flyway from the ER doc (orders, order_items, order_status_history, idempotency_records).
- Clients: CartClient, UserClient, ProductClient, InventoryClient, PaymentClient, VendorClient, NotificationClient,
  each with timeouts, retry policy and error mapping as documented.
- IdempotencyService (request hash, replay stored response, 422 on mismatch, do NOT store on 503 unknown outcomes).
- Checkout, pay, cancel (user and admin), vendor list/detail/ship item, admin list/detail/deliver, user list/detail,
  following each sequence diagram step by step, including every compensation branch.
- Order status changes only through one OrderStateMachine method that validates transitions, writes history and uses
  optimistic locking (@Version) with a bounded retry on conflict.
- OrderExpiryJob (60 s) and IdempotencyCleanupJob (hourly).
- Notifications fire-and-forget (never fail the business call).

Tests: checkout replay with the same key returns the same order; out-of-stock cancels the order; payment declined →
PAYMENT_FAILED then a retry succeeds; payment timeout + retry with the same key → single charge; cancel after confirm
triggers refund + returns; vendor sees only own items; expiry job cancels unpaid orders and releases stock.
WireMock every downstream.
```
