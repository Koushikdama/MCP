# 02 — user-service Prompt

```text
Build user-service (phase P1). Add it to the root pom modules.

Read fully: docs/04-user-service/*, docs/01-cross-cutting/02-authentication-authorization.md and
docs/01-cross-cutting/07-roles-and-permissions.md.

Implement exactly:
- Flyway V1 migration from 01-entities-and-er-diagram.md (users, roles, role_permissions, user_roles, role_audit_events, refresh_tokens, addresses).
- Every endpoint in 03-api-endpoints.md (auth, me, addresses, admin users, internal endpoints, JWKS) with the
  documented request/response records, validation, status codes and error codes.
- JWT: RS256 via NimbusJwtEncoder, kid header, claims iss/aud/sub/email/name/roles/iat/exp/jti, 15 min TTL,
  keys loaded from PEM paths (JWT_PRIVATE_KEY_PATH / JWT_PUBLIC_KEY_PATH). JWKS endpoint publishing the public key.
- Refresh tokens: random 256-bit, stored as SHA-256, 7 days, rotation with family_id and reuse detection
  (reuse → revoke whole family).
- BCrypt(12) on Schedulers.boundedElastic(), dummy-hash check for unknown emails, lockout 5 attempts / 15 min.
- RBAC: roles / role_permissions / role_audit_events tables with seeded system roles; admin role CRUD, permission
  catalog, role assignment with rules R1–R12 (reserved names, immutable system roles, ROLE_IN_USE, LAST_ADMIN, audit).
  Tokens carry `permissions` = union of role permissions (ADMIN expands to the full catalog).
  Admin user endpoints use hasAuthority('users:read' / 'users:manage'); role endpoints use hasRole('ADMIN').
- Address rules (max 5, single default, promotion on delete).
- Admin bootstrap ApplicationRunner from ADMIN_EMAIL / ADMIN_PASSWORD.
- NotificationClient fire-and-forget WELCOME on signup (failure must not fail signup).
- This service validates its own tokens too (resource server pointing at its own JWKS, or a local decoder with the public key).

Tests: signup duplicate email 409; signin wrong password increments attempts and locks on 5th; refresh rotation + reuse
detection; USER gets 403 on /api/v1/admin/users; a custom role with users:read can list users but gets 403 on status
change; deleting an assigned role → 409 ROLE_IN_USE; revoking the last admin → 409 LAST_ADMIN; system role edit → 409; user A cannot update user B's address (404); JWKS returns the kid.
Follow the sequence diagrams in 04-sequence-flows.md for ordering and transaction boundaries.
```
