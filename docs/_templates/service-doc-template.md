# Service Documentation Template

Every service folder `docs/<NN>-<service>/` contains exactly these five files, in this structure.

---

## `README.md`
1. **Purpose**: 2–3 sentences.
2. **Responsibilities**: bullet list (what it owns), plus **Not responsible for** (what it delegates).
3. **At a glance** table: port, database, base package, Eureka name, gateway prefixes.
4. **Dependencies**: services it calls (internal endpoints used) and services that call it.
5. **Configuration**: `application.yml` excerpt + environment variables table (name, default, description).
6. **Package structure**: the layered tree with real class names.
7. **Business rules**: numbered list of invariants (e.g. "max 5 addresses per user").
8. **Scheduled jobs** (if any): name, schedule, what it does.
9. **Links** to the other 4 files.

## `01-entities-and-er-diagram.md`
1. **ER diagram** (Mermaid `erDiagram`) of the service's own tables. External references shown as notes, not FKs.
2. One section **per table**: column table (column, type, null, default, constraints, description), indexes, Java entity class sketch.
3. **Enums** used.
4. **Flyway `V1__create_tables.sql`**: complete DDL.
5. **Sample data** (a couple of rows).

## `02-class-diagram.md`
1. **Layered class diagram** (Mermaid `classDiagram`): controllers → services → repositories/clients, entities, key DTOs, exceptions, with key methods and their reactive return types (`Mono<…>` / `Flux<…>`).
2. **DTO catalog**: every request/response record with fields and validation annotations.
3. **Exceptions**: class → error code → HTTP status.
4. **Mapper** responsibilities.

## `03-api-endpoints.md`
Start with a summary table: `# | Method | Path | Access | Description`.
Then **one section per endpoint**, always in this order:

```
### <n>. <Title>
| | |
|---|---|
| Method & path | `POST /api/v1/...` |
| Via gateway | `http://localhost:8080/api/v1/...` |
| Access | 🌐 / 👤 / 🏪 / 🛡️ (+ ownership rule) |
| Idempotent | yes/no (+ how) |

**Request headers** — table
**Path / query parameters** — table (name, type, required, default, validation)
**Request body** — JSON example + validation table (field, type, required, rules)
**Processing flow** — numbered steps (validation → auth/ownership → DB → downstream calls → response)
**Success response** — status + headers + JSON example
**Error responses** — table (status, code, when)
**curl example**
```
Finish with the internal endpoints (same format, marked "Internal — not routed by gateway").

## `04-sequence-flows.md`
One Mermaid `sequenceDiagram` per important flow (happy path **and** main failure paths with `alt/else`), each followed by a short "Notes" list (transactions, idempotency, compensations, timeouts). Include any state diagrams (`stateDiagram-v2`).
