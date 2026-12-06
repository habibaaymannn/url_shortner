# Implementation Plan: URL Shortener v1

**Branch**: Not created (no branch hook configured) | **Date**: 2026-12-06 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification at `specs/001-url-shortener-v1/spec.md`

## Summary

Extend the existing Spring Boot URL-shortening monolith incrementally. Preserve PostgreSQL as the durable source for links and clicks, add a 24-hour Redis cache-aside lookup for redirects, normalize referrers to origins and expose paginated click history, keep Kafka analytics asynchronous and best-effort, and limit link creation with a shared Redis-backed token bucket. Add focused automated tests, health checks, Compose service policies, a README/design record, and a repeatable latency measurement.

The current API paths and response semantics remain stable. The public stats contract is extended with click-history pagination and origin-only values. No API gateway, authentication system, or microservices are introduced.

## Technical Context

**Language/Version**: Java 21

**Primary Dependencies**: Spring Boot 4.1.1; Spring Web MVC, Spring Data JPA, Spring for Apache Kafka, Spring Data Redis (new), Spring Boot Actuator (new), Bucket4j Redis/Lettuce integration (new), OpenAPI Generator Maven Plugin (new); Maven Wrapper

**Storage**: PostgreSQL remains authoritative for links and click events. Redis stores expiring link mappings and rate-limit bucket state. Kafka transports click events.

**Testing**: JUnit 5 and Mockito via `spring-boot-starter-test` (new); existing `spring-boot-starter-kafka-test` and Embedded Kafka; PostgreSQL and Redis Testcontainers for integration tests.

**Target Platform**: Java 21 on a container-compatible server; local integration runs through Docker Compose. This plan stays provider-agnostic.

**Project Type**: Single Spring Boot REST service; existing controller/service/repository/entity layering, with OpenAPI-generated API interfaces and wire DTOs.

**Performance Goals**: At least 95% of redirects under 100 ms at the documented reference workload; 100 million redirects/month (about 39/s average); 10 million durable links. Measure with k6 and record conditions and results.

**Constraints**: No login for creation, redirects, or stats. Generated codes remain 7 characters; aliases remain 3-20 allowed characters. Links and their click records have no independent expiration in v1. Redis failure falls back to PostgreSQL for redirects. Kafka failure may lose click events but MUST NOT prevent redirects. Creation alone is rate-limited; the limit is configurable, initially 20 requests/minute/client IP. The limiter fails open during Redis outage to preserve service availability.

**Scale/Scope**: One application service with horizontal instances possible; 10 million link mappings and 100 million redirect events/month. Click records are retained for the link lifetime, so storage grows by up to 1.2 billion rows per year at target redirect volume. Reconcile the earlier 1.4 GB / 2 GB estimate before claiming storage capacity; it does not include lifetime click rows and indexes.

## Constitution Check

| Principle | Gate | Plan alignment |
|---|---|---|
| Requirements define work | PASS | Each planned change maps to an FR or SC in the feature spec; no unrelated API or service is added. |
| Clean, simple, maintainable code | PASS | Keep one application and the existing layer boundaries. Redis and rate limiting are included because they are explicit requirements; no gateway or microservices are introduced. |
| Useful comments | PASS | Add concise comments to changed classes/methods and non-obvious cache, origin-normalization, and failure behavior; avoid line-by-line comments. |
| Automated tests | PASS | Add unit tests and integration coverage for API, Redis, Kafka, and limit behavior. |
| Preserve link correctness and user data | PASS | PostgreSQL remains authoritative; cache failures fall back to it; data backfill preserves click rows and timestamps while removing referrer paths/queries; analytics failure never changes redirect destination. |

No constitution violations are identified. Re-check these gates after design artifacts and task generation.

## Project Structure

### Documentation (this feature)

```text
specs/001-url-shortener-v1/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   └── openapi.yaml
└── tasks.md                 # created later by $speckit-tasks
```

### Source Code (repository root)

```text
src/main/java/com/example/url_shortner/
├── config/                  # existing Kafka config; add cache/health configuration
├── controller/              # keep existing controllers; implement generated API interfaces
├── dtos/                    # internal DTOs only; public wire models generated from OpenAPI
├── entity/                  # existing Link and Click entities; store referrer origin
├── exceptionhandler/        # existing functional error mapping; add 429 response behavior
├── kafka/                   # existing producer/consumer; normalize and bound publication
├── mapper/                  # existing LinkMapper; adapt mappings to generated public models
├── ratelimit/               # new creation-only rate-limit service/interceptor
├── repository/              # existing JPA repositories; add keyset click-history query
└── service/                 # existing URL service; use cache and origin normalizer

src/main/resources/
├── application.yaml         # add Redis, cache, limit, actuator settings
└── db/                      # add a one-time origin-normalization migration/script

src/test/java/com/example/url_shortner/
├── controller/              # HTTP contract and create/redirect integration tests
├── service/                 # URL service and origin-normalization unit tests
├── cache/                   # cache hit/miss/TTL/outage tests
├── kafka/                   # Embedded Kafka event-flow and outage tests
└── ratelimit/               # creation limit and Redis failure tests

compose.yaml                 # existing Postgres/Kafka; add Redis, checks, and restart policies
compose.app.yaml             # new full-stack overlay with app healthcheck and restart policy
Dockerfile                   # new app image for the Compose overlay
README.md                    # new run/API/configuration/design/measurement guide
scripts/migrations/           # one-time backfill for existing full referrers
scripts/performance/          # repeatable k6 redirect profile
```

**Structure Decision**: Extend the existing single-project Spring Boot layout, including its existing `mapper/LinkMapper.java`. `contracts/openapi.yaml` is the source of truth for HTTP operations and public JSON models. Add the OpenAPI Generator Maven Plugin to run during `generate-sources`, using the Spring generator to generate API interfaces and models only (`interfaceOnly`, `useTags=true`, and generated server/controller implementations disabled) under `target/generated-sources/openapi`. Use distinct packages such as `com.example.url_shortner.openapi.api` and `.model`. Keep handwritten `UrlController` and `RedirectController` and their business logic; have `UrlController` implement generated interfaces for `Urls` and `Statistics`, and `RedirectController` implement the `Redirects` interface. Adapt `LinkMapper` to map service/entity data to generated public response models, and map generated request models into existing service inputs where needed. Replace overlapping public DTOs (`UrlCreationRequest`, `ShortUrlResponse`, `StatsResponse`) with generated models after matching their wire shape to current behavior; retain handwritten DTOs only for internal service-layer needs. Do not maintain a second handwritten copy of an OpenAPI request/response model. Generated sources are build output and must never be edited directly. Actuator health remains Spring Boot-managed and is not part of the generated API contract.

## Design Decisions

1. **Authoritative storage and link cache**: Cache an immutable redirect lookup value keyed by short code. On miss, load from PostgreSQL and populate Redis with a fixed 24-hour TTL. Redis get/put errors are logged and measured but do not fail a redirect; PostgreSQL remains the source of truth.
2. **Referrer privacy and data migration**: Normalize before Kafka publication and again at consumption. Store only scheme, host, and non-default port. Convert existing values with a reviewed, repeatable migration; invalid historical values become `NULL`/`direct`, while click IDs, link IDs, and timestamps remain intact. Back up the database before applying the migration.
3. **Click history contract**: Keep existing stats fields and add newest-first click records through a cursor-based response. Use `clicked_at` plus click ID as a stable cursor and index `(link_id, clicked_at DESC, id DESC)`. Default page size is 50; maximum is 100. Keep the click total calculated from click records as previously decided; use grouped SQL for referrer-origin counts.
4. **Kafka failure behavior**: Capture click time before producer send, do not wait for broker acknowledgement, set a short configurable producer enqueue bound (initially 50 ms), and handle both immediate and asynchronous failures. Drop events that cannot be published; don't add an outbox in v1. Measure this behavior against redirect latency.
5. **Creation rate limit**: Use a shared Redis-backed token bucket for link creation only, initially 20 tokens/minute per client IP. Return 429 with `Retry-After` when exhausted. Resolve client IP from the socket by default; honor forwarded headers only behind an explicitly trusted proxy. Fail open if Redis is unavailable, log/measure that degradation, and do not apply this limiter to redirect or stats paths.
6. **Health and restart behavior**: Add Actuator health/liveness/readiness endpoints with details hidden. Redis and Kafka are optional for readiness; PostgreSQL is required for durable writes and cache misses. Pin Compose image versions, add health checks and restart policies for PostgreSQL, Redis, and Kafka, and add a Dockerfile plus separate Compose overlay for the app container with a readiness healthcheck and restart policy. Keep the base Compose file suitable for Maven/IDE development so Spring Boot's Docker Compose support does not start a duplicate app container; disable Docker Compose lifecycle management inside the app container.
7. **Testing and performance**: Add JUnit/Mockito tests, Postgres/Redis Testcontainers integration coverage, and Embedded Kafka pipeline coverage. Use k6 thresholds for redirect p95 and error rate. Treat a local load run as a reproducible measurement, not proof of monthly 99.9% uptime.

The README and this design document MUST include exactly: "Statistics are public by design, matching the open-access requirement. Referrers are stored as origins only."

Blank or whitespace-only aliases continue to mean "no alias provided," matching the current service behavior. Nonblank aliases are validated against the agreed 3-20 character rule.

## Implementation Sequence

1. Configure OpenAPI Generator in Maven to generate Spring API interfaces and public models from `contracts/openapi.yaml` during `generate-sources`; verify generated code compiles, then adapt the existing controllers to implement the generated interface(s). Compare current DTO JSON fields, nullability, date formats, and validation before replacing duplicate public DTOs. Retain service/internal DTOs only where needed, and add characterization coverage for existing HTTP behavior.
2. Add remaining test infrastructure and baseline coverage for current API behavior; keep existing response contracts stable.
3. Add Redis to Compose and configuration, then implement and test the fail-open 24-hour link cache.
4. Implement origin normalization, historic referrer backfill, click-history cursor response, and the supporting database index.
5. Bound Kafka publication waits and test success, consumer persistence, and Kafka-outage redirects.
6. Add configurable Redis-backed creation limiting and HTTP 429 behavior; verify redirects and stats bypass the limiter.
7. Add minimal Actuator health checks, dependency restart/health policies, and a full-stack Compose overlay for the app container.
8. Write the README and k6 script under `scripts/performance/`, run the documented validation profile, and record actual latency results and environment.

## Verification Strategy

- Unit: OpenAPI generation and controller/interface compatibility, alias validation, origin normalization, cache wrapper fallback, rate-limit decisions, Kafka send failures.
- HTTP integration: current create statuses, 302 `Location`, 404 behavior, public stats, paginated records, origin-only referrers, and HTTP 429.
- Persistence: PostgreSQL Testcontainer verifies unique mapping, click retention, count/referrer aggregates, migration behavior, and keyset ordering.
- Cache: Redis Testcontainer verifies miss/populate/hit, fixed TTL expiry, and database fallback when Redis is stopped.
- Kafka: Embedded Kafka verifies producer-to-consumer persistence and timestamp/referrer values. A bounded outage test verifies redirects continue and events may be lost.
- Operational: health endpoint exposes no sensitive details; readiness treats Redis/Kafka as optional. Compose restarts supporting services.
- Performance: k6 warms the cache, runs the documented average and burst profiles, checks p95 below 100 ms and error rate, and records CPU/memory/container versions. Separately measure cold-cache and Redis/Kafka outage behavior.
- Availability: 99.9% is a monthly operational SLO and cannot be established by a short local test; document how deployment monitoring would measure it.

## Open Operational Risks

- Lifetime click retention at 100 million events/month may require substantially more than the earlier 1.4 GB / 2 GB estimate. Recalculate PostgreSQL table and index growth before claiming capacity.
- Public stats expose original URLs, timestamps, and referrer origins. The approved exact privacy statement must appear in the README and design document.
- The rate-limit default is a starting value and must be configurable for shared-NAT clients and the deployment's actual traffic.
- Compose can provide a local app restart policy; the production hosting platform and its multi-instance deployment policy remain unspecified.
