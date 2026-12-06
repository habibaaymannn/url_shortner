# Data Model: URL Shortener v1

## Short Link

Represents the durable mapping from a public short code to its destination.

| Attribute | Type / constraint | Notes |
|---|---|---|
| `id` | UUID, primary key | Existing identity used by click events. |
| `shortCode` | String, unique, 3-20 chars | Auto-generated code is fixed at 7 chars; aliases are 3-20 chars using letters, digits, `_`, or `-`. |
| `originalUrl` | String, required, max 2048 chars | Valid HTTP or HTTPS URL. Invalid input returns HTTP 400 with a clear validation message; over-limit input returns `originalUrl must be 2048 characters or fewer.` Immutable in v1. |
| `createdAt` | Local date-time | Preserve current response and stored semantics. |

Short links do not expire in v1. PostgreSQL remains authoritative. A unique constraint on `short_code` is required to prevent duplicate mappings under concurrent creation.

## Click

Represents an analytics event that the Kafka consumer persisted for a link.

| Attribute | Type / constraint | Notes |
|---|---|---|
| `id` | UUID, primary key | Stable tie-breaker for cursor pagination. |
| `linkId` | UUID, required foreign key to Short Link | Existing many-to-one relationship. |
| `clickedAt` | Existing local date-time representation, required | Derived from the Kafka record timestamp. Returned newest first. |
| `referrerOrigin` | Nullable string, max 255 chars | Stored in the existing `clicks.referrer` column to avoid an unnecessary column rename. Store scheme, host, and non-default port only. Persist `NULL` when absent or unusable; report as `direct`. |

Click records are retained for the lifetime of their link. Device information is not collected. Kafka outages can cause events to be lost before persistence, as accepted for v1.

### Referrer normalization

- Parse a referrer as a URI and retain only a normalized HTTP/HTTPS origin.
- Remove user information, path, query, and fragment before publication to Kafka and before database persistence.
- Lowercase scheme and host; omit default ports (80 for HTTP and 443 for HTTPS).
- Treat absent, unsupported, or malformed referrers as `NULL` in storage and `direct` in API output.
- Backfill existing click rows: normalize valid full referrer URLs; set invalid values to `NULL`. Preserve click IDs, link IDs, and timestamps.

## Click event

The Kafka message key remains the link UUID. The message value carries only the normalized referrer origin (empty for absent), and the Kafka record timestamp carries the click time captured before sending. The consumer persists one Click per successfully consumed event. Unpublished events are not queued or replayed in v1.

## Link cache entry

| Attribute | Type | Notes |
|---|---|---|
| Key | `link:{shortCode}` | Lookup by short code. |
| Value | Immutable redirect lookup DTO | Contains link UUID, short code, and original URL; no click analytics. |
| TTL | 24 hours, fixed | Reads do not extend expiration. |

Redis is disposable cache state. Cache miss or Redis failure falls back to PostgreSQL. Link mappings are immutable in v1, so no update invalidation flow is required.

## Creation rate-limit counter

Redis stores a shared counter keyed by a normalized client IP identifier for link creation. The initial configurable policy allows 20 requests per minute and is set in `application.yaml`. The counter expires after its 60-second window; requests above the limit receive HTTP 429 and `Retry-After`. Redirects and statistics do not consume the counter. If Redis is unavailable, creation is allowed and a warning is logged.

Client IP is taken from the socket unless a trusted proxy is configured. Forwarded-IP headers are trusted only when supplied by that configured proxy.

## Indexes and volume

- Existing unique index/constraint on `links.short_code` remains mandatory.
- Add a composite click index on `(link_id, clicked_at DESC, id DESC)` for aggregate filtering and cursor-based newest-first history.
- Retaining every click at 100 million redirects/month yields up to 1.2 billion click rows/year. Recalculate actual table and index growth; the earlier 1.4 GB / 2 GB estimate excludes lifetime click records.
