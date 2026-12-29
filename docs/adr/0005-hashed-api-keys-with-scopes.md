# 5. Hashed API keys with scopes

Status: accepted

## Context

The callers are a few internal backends and an operator. There is no end-user login. An identity provider (OAuth2 client credentials) would be the long-term answer, but it adds infrastructure that this service does not need yet.

## Decision

- Clients send `X-API-Key`. The service stores only `SHA-256(key)`, configured as `name|scopes|hash` entries.
- The presented key is hashed and compared with every configured hash using `MessageDigest.isEqual` (constant time, no early exit).
- Scopes become Spring Security authorities: `payments:read` for `GET /api/**`, `payments:write` for other `/api/**` calls, `metrics:read` for Prometheus.
- Default deny: any path not listed is rejected.
- The webhook endpoint is not behind API keys. Its authentication is the Stripe signature.

A plain SHA-256 (not bcrypt) is fine here because keys are long random strings, not human passwords: brute force over 40 random characters is not feasible, and a fast hash keeps per-request cost low.

## Consequences

- A leaked configuration file does not leak usable keys.
- Rotating a key means adding the new hash, moving the client, then removing the old hash.
- Moving to OAuth2 later only replaces the filter: the scope names and rules stay.
