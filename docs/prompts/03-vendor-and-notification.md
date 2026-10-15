# 03 — vendor-service + notification-service Prompt

```text
Build notification-service first, then vendor-service (phase P2). Add both to the root pom.

Read fully: docs/11-notification-service/*, docs/05-vendor-service/*, and the vendor/notification/user rows of
docs/01-cross-cutting/03-inter-service-communication.md §5.

notification-service:
- Flyway from its ER doc. Public endpoints (list, unread-count, mark read, read-all) with ownership by JWT sub.
- POST /internal/v1/notifications returns 202 immediately, then resolves recipients (USER / VENDOR via vendor-service
  batch / ADMINS via user-service) and writes in-app rows; EMAIL channel goes through the EmailSender interface with the
  MockEmailSender implementation (masked log + email_logs row). Errors in the detached chain are logged, never thrown.
- Scheduled cleanup jobs from the README.

vendor-service:
- Flyway from its ER doc. All public, vendor (me) and admin endpoints + internal by-user and batch endpoints.
- Status machine exactly as documented (re-apply after REJECTED, VENDOR_APPLICATION_EXISTS otherwise).
- Approve: call user-service internal grant VENDOR FIRST, then update status + history in a DB transaction
  (no HTTP call inside a DB transaction). Suspend/reactivate call product-service visibility endpoint
  (stub with WireMock in tests until product-service exists). Notifications per the docs.
- Public responses never include email, phone or GSTIN.

Tests: re-apply after rejection; approve is idempotent; suspend triggers visibility call; USER cannot approve (403);
notification list only returns own rows.
```
