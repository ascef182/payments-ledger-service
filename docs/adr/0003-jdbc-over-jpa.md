# 3. Plain SQL with JdbcClient instead of JPA

Status: accepted

## Context

The persistence code relies on PostgreSQL features: `INSERT ... ON CONFLICT DO NOTHING RETURNING`, `SELECT ... FOR UPDATE SKIP LOCKED`, `jsonb`, deferred constraints, and savepoints. The domain has few tables and the queries matter more than object graphs.

## Decision

Use Spring's `JdbcClient` with explicit SQL and small record mappers. Flyway owns the schema.

## Consequences

- Every statement that touches money is visible and reviewable as SQL, which is what a reviewer of a payments system wants to read.
- No lazy loading, dirty checking or flush ordering to reason about inside the critical transaction.
- More mapping code than JPA. Acceptable for six tables; for a large CRUD-heavy domain JPA would win.
