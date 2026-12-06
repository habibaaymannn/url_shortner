# Research: URL Shortener v1

**Date**: 2026-12-06

This research resolves the implementation choices needed by the feature plan. The existing monolith remains the application boundary; no API gateway or microservices are introduced.

## OpenAPI-first HTTP boundary

**Decision**: Use the existing `contracts/openapi.yaml` as the source of truth and add the OpenAPI Generator Maven Plugin with the Spring generator. Run it during Maven `generate-sources`, generate API interfaces and models only, and keep generated output under `target/generated-sources/openapi`. The existing handwritten controllers remain in place and implement the generated interfaces; their service/business logic is adapted, not regenerated. Replace duplicate public HTTP DTOs with generated models where the schemas match, and keep only DTOs that serve internal boundaries. Actuator health stays outside this API spec because Spring Boot Actuator owns that endpoint.

**Rationale**: The repository currently has handwritten `UrlController`, `RedirectController`, and public DTO records, but its `pom.xml` has no OpenAPI Generator plugin. An OpenAPI document by itself does not generate Java sources. Configuring generation in Maven makes the contract executable and lets controllers compile against its declared operations and types without creating a second controller implementation.

**Migration constraint**: Before removing or changing each handwritten DTO, compare its JSON property names, nullability, date/time representation, and validation behavior with the generated model and existing API responses. Keep current routes and response semantics. Never edit generated files directly; update the YAML and regenerate them.

Sources: [OpenAPI Generator Maven plugin](https://openapi-generator.tech/docs/plugins/), [Spring generator options](https://openapi-generator.tech/docs/generators/spring/).

## Redis cache-aside

**Decision**: Add Spring Boot's `spring-boot-starter-data-redis` and use Spring's cache abstraction with a fixed 24-hour TTL. Use the short code as the key and cache only the immutable link mapping fields needed by redirects. PostgreSQL remains authoritative.

**Rationale**: The required flow is cache read, PostgreSQL lookup on miss, cache population, and PostgreSQL fallback if Redis is unavailable. A fixed TTL matches the product requirement; ordinary TTL does not slide forward on each read. The default Spring cache error handler rethrows provider errors, so explicit fail-open cache error handling is required.

**Alternatives considered**:

- Keep all redirects database-only: simpler, but does not meet the explicit Redis/cache requirement.
- Make Redis authoritative: rejected because cache loss must not lose link mappings.
- Use a sliding time-to-idle expiration: rejected because the requirement is a fixed 24-hour lifetime and does not need Redis-version-specific behavior.

**Validation**: Test cache miss and population, repeated hit without a repository lookup, expiry and reload, and Redis read/write failure with PostgreSQL fallback.

Sources: [Spring Boot Redis support](https://docs.spring.io/spring-boot/4.1/reference/data/nosql.html), [Spring Data Redis cache](https://docs.spring.io/spring-data/redis/reference/redis/redis-cache.html), [Spring Framework cache error handling](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/cache/interceptor/CacheErrorHandler.html), [Redis EXPIRE](https://redis.io/docs/latest/commands/expire/).

## Asynchronous Kafka analytics

**Decision**: Continue using `KafkaTemplate.send()` without waiting for its future. Capture the click time before sending, bound the producer's synchronous metadata/buffer wait, catch synchronous errors, and log or meter asynchronous completion failures. A click event that cannot be published during an outage may be lost in v1; the redirect must continue.

**Rationale**: `send()` is asynchronous with respect to broker acknowledgement, but it can block before returning while fetching metadata or waiting for buffer space. The current `max.block.ms` is 2000, which can exceed the 100 ms redirect target. The accepted best-effort outage policy does not justify adding an outbox or durable queue.

**Alternatives considered**:

- Wait for Kafka acknowledgement in the redirect request: rejected because analytics availability would gate redirect latency and success.
- Add a durable outbox/replay queue: rejected for v1 because the accepted outage policy allows lost analytics events.
- Keep the current two-second `max.block.ms`: rejected because a Kafka outage can stall a redirect well beyond its target.

**Validation**: Use the existing Kafka test starter and `@EmbeddedKafka` to verify producer-to-consumer persistence. Separately simulate synchronous and asynchronous send failures and verify the redirect response still succeeds. Measure the bounded wait under outage conditions.

Sources: [Spring Kafka sending messages](https://docs.spring.io/spring-kafka/reference/kafka/sending-messages.html), [Apache Kafka producer configuration](https://kafka.apache.org/43/configuration/producer-configs/), [Spring Kafka testing](https://docs.spring.io/spring-kafka/reference/testing.html), [Spring Boot Kafka testing](https://docs.spring.io/spring-boot/reference/messaging/kafka.html).

## Click-history pagination

**Decision**: Use newest-first keyset pagination for click records, with a stable sort on `(clickedAt, id)`, and add a matching database index on `(link_id, clicked_at DESC, id DESC)`. Keep `totalClicks` and referrer-origin aggregates; don't calculate a full total row count for every history page.

**Rationale**: Click records are retained for the lifetime of a link and can grow to large row counts. Offset pagination becomes slower at deep offsets, while keyset pagination uses the last returned timestamp and identifier to continue. A matching index supports both the link filter and stable ordering.

**Plan defaults**: Return 50 entries by default, cap each page at 100, and return an opaque cursor for the next page. The cursor is an API implementation detail and will be documented in the contract.

**Validation**: Verify ordering for equal timestamps, no duplicates or gaps between pages, maximum page size enforcement, and query use of the link/timestamp index.

Sources: [Spring Data JPA scrolling](https://docs.spring.io/spring-data/jpa/reference/data-commons/repositories/scrolling.html), [Spring Data JPA keyset queries](https://docs.spring.io/spring-data/jpa/reference/jpa/query-methods.html).

## Referrer-origin privacy

**Decision**: Parse the incoming referrer as a URI before publishing it. Retain only normalized scheme, host, and non-default port; discard user information, path, query, and fragment. Treat missing or unparseable values as `direct` in statistics and `NULL` in storage. Apply the same normalization in the consumer as a defensive boundary. Add a one-time data backfill to remove paths and queries from existing stored referrers without deleting click records.

**Rationale**: The user explicitly chose public statistics with origin-only referrers. Normalizing before Kafka ensures full referrer URLs are not copied into a queue, and normalizing at the consumer prevents malformed or older events from reintroducing sensitive data. Historical rows must also be scrubbed to satisfy the storage rule.

**Alternatives considered**:

- Strip paths only when serializing stats: rejected because it leaves the sensitive values stored and queued.
- Preserve full referrers in Kafka and PostgreSQL: rejected by the accepted privacy requirement.
- Drop the entire referrer for every click: rejected because origin-level breakdowns are explicitly required.

## Creation rate limit

**Decision**: Use a simple shared Redis counter with a 60-second expiry for `POST /api/urls` only. Set the initial configurable default to 20 requests per minute per client IP in `application.yaml`; return HTTP 429 with `Retry-After` when exceeded. Do not limit redirects or statistics. If Redis is unavailable, allow creation and log a warning.

**Rationale**: Shared counter state applies the configured limit across application instances without adding a rate-limiting library. A per-process counter would reset on restart and split the limit across instances. No gateway is added.

**Proxy consideration**: Use the socket peer address unless the deployment explicitly configures a trusted proxy. Forwarded-IP headers are spoofable when accepted from arbitrary clients; a trusted edge must strip client-provided forwarded headers and write its own.

**Validation**: Verify the allowed quota and expiry, 429 and retry hint after exhaustion, independent counters for separate clients, redirects/statistics remain unthrottled, and the warning plus allowed creation behavior if Redis is down.

Sources: [RFC 6585 section 4 (429)](https://www.rfc-editor.org/rfc/rfc6585#section-4), [Spring forwarded-header guidance](https://docs.spring.io/spring-framework/reference/7.0-SNAPSHOT/web/webmvc/filters.html).

## Flyway migration location

**Decision**: Use Flyway with PostgreSQL support for schema and data migrations. Place versioned SQL scripts in Spring Boot's default `src/main/resources/db/migration` location. Back up and baseline existing databases before enabling migrations; include an initial schema migration for fresh databases and a later referrer-normalization migration. Do not use Hibernate schema update as a second schema-management mechanism.

**Rationale**: One migration mechanism gives both existing databases and fresh installations an ordered schema history. Spring Boot documents `classpath:db/migration` as Flyway's default and requires the database-specific Flyway module for PostgreSQL.

**Validation**: Verify a backed-up existing database can be baselined and migrated without losing links or clicks, and a clean database can be initialized from the versioned scripts.

Source: [Spring Boot database initialization and Flyway](https://docs.spring.io/spring-boot/how-to/data-initialization.html).

## Health and operations

**Decision**: Add Spring Boot Actuator and expose only a minimal health endpoint. Keep health details hidden. Separate liveness from readiness; database health is required for readiness, while Redis and Kafka are optional because redirects have database fallback and analytics are best-effort. Set restart policies and health checks for Compose-managed dependencies. The application runtime's restart policy depends on its deployment environment, which is not currently specified.

**Rationale**: Health checks help operators detect and restart unhealthy processes without treating optional cache or analytics outages as a total application outage. The current Compose file has PostgreSQL and Kafka but no application container.

Source: [Spring Boot Actuator endpoints and health probes](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html).

## Automated tests and performance measurement

**Decision**: Add `spring-boot-starter-test`; retain the existing Kafka test starter. Use focused service/controller tests plus an integration test with PostgreSQL and Redis test containers, and use `@EmbeddedKafka` for the click producer/consumer flow. Use k6 for repeatable latency runs and record load profile, environment, error rate, and p95 in the README.

**Rationale**: Testcontainers exercises the same database/cache families used by the app, while Embedded Kafka is already supported by the test dependency. k6 can express a p95 latency threshold and return a failing exit status when the target is missed.

Sources: [Spring Boot Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html), [Spring Kafka testing](https://docs.spring.io/spring-kafka/reference/testing.html), [Grafana k6 thresholds](https://grafana.com/docs/k6/latest/using-k6/thresholds/).

## Scale and retention estimate

Click records are retained for the lifetime of links. At 100 million redirects per month, that is up to 1.2 billion click rows per year if every redirect is recorded. The earlier 1.4 GB / 2 GB estimate must be rechecked because it does not account for an unbounded click table and its indexes. The plan keeps the requested retention policy but requires a storage/load estimate and monitoring before claiming the scale target is met.
