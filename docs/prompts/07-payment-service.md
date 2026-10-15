# 07 — payment-service Prompt

```text
Build payment-service (phase P6). Add it to the root pom.

Read fully: docs/10-payment-service/* and payment rows of docs/01-cross-cutting/03-inter-service-communication.md.

Implement exactly:
- Flyway from the ER doc (payments, refunds).
- PaymentProvider interface + MockPaymentProvider with the documented test tokens (tok_visa, tok_mastercard, tok_fail,
  tok_insufficient, tok_slow, fail@upi) and simulated latency.
- Internal charge: a decline is 201 with status FAILED (not an HTTP error). The same idempotencyKey returns the original
  payment with 200 and no new charge (unique constraint + catch duplicate-key race → load existing).
- Internal refund (full amount only in v1, idempotent by key, REFUND_NOT_ALLOWED rules).
- Public own-payment endpoints and admin list; never expose full card/UPI data.

Tests: idempotent replay under two concurrent identical requests yields one row; tok_fail → FAILED; refund twice with
the same key → one refund; user cannot read another user's payment (404).
```
