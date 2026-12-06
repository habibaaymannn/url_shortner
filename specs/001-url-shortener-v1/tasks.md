---
description: "Dependency-ordered implementation tasks for URL Shortener v1"
---

# Tasks: URL Shortener v1

**Input**: Design documents from `specs/001-url-shortener-v1/`

**Prerequisites**: `spec.md`, `plan.md`, `research.md`, `data-model.md`, and `contracts/openapi.yaml`

**Tests**: Included because the feature specification and project constitution require automated unit and integration tests. Write relevant tests before the implementation tasks and verify expected failures before implementing behavior.

**Organization**: Tasks are grouped by user story. Shared build and contract prerequisites are in Setup and Foundational phases.

## Phase 1: Setup

**Purpose**: Add build support required to work against the reviewed project.

- [ ] T001 Add `spring-boot-starter-test` and PostgreSQL/Redis Testcontainers test dependencies in `pom.xml`, keeping the existing Kafka test starter.
- [ ] T002 Configure OpenAPI Generator Maven Plugin in `pom.xml` to read `specs/001-url-shortener-v1/contracts/openapi.yaml`, run in `generate-sources`, and generate Spring API interfaces and models only under `target/generated-sources/openapi` with `com.example.url_shortner.openapi.api` and `com.example.url_shortner.openapi.model` packages, `interfaceOnly`, `useTags=true`, and no generated server/controller implementations.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Protect the existing HTTP contract, connect generated types to the existing application, and make shared Redis infrastructure available.

- [ ] T003 [P] Add HTTP characterization tests for the existing create, redirect, and stats routes, statuses, headers, and JSON fields in `src/test/java/com/example/url_shortner/controller/ExistingApiContractTest.java`.
- [ ] T004 Adapt `src/main/java/com/example/url_shortner/controller/UrlController.java` and `src/main/java/com/example/url_shortner/controller/RedirectController.java` to implement their generated API interfaces; update `src/main/java/com/example/url_shortner/mapper/LinkMapper.java` and `src/main/java/com/example/url_shortner/service/UrlService.java` to use generated public models while preserving `Short Link.shortCode`, `Short Link.originalUrl`, and `Short Link.createdAt` from `specs/001-url-shortener-v1/data-model.md`; remove overlapping public DTOs only where generated models fully replace their role.
- [ ] T005 Add Spring Data Redis and a Redis service with health check and restart policy to `pom.xml` and `compose.yaml`; keep PostgreSQL as the durable source of link mappings.

**Checkpoint**: Maven generation and compilation succeed, existing controllers implement generated interfaces, and characterization tests preserve current public behavior.

---

## Phase 3: User Story 1 - Create and use a short link (Priority: P1)

**Goal**: Preserve public link creation and redirection behavior while enforcing the agreed configurable creation-only limit.

**Independent Test**: Create generated and aliased links without credentials, verify their returned codes and redirects, then verify invalid/duplicate requests and HTTP 429 behavior while redirects remain available.

### Tests for User Story 1

- [ ] T006 [P] [US1] Add service unit tests for generated-code length, alias validation, duplicate-code collision handling, and URL validation in `src/test/java/com/example/url_shortner/service/UrlServiceTest.java`; cite `specs/001-url-shortener-v1/data-model.md` Short Link.shortCode and Short Link.originalUrl as canonical constraints.
- [ ] T007 [P] [US1] Add create-and-redirect integration tests for HTTP 201, 302 `Location`, 404, alias 400/409, unauthenticated access, and an over-2048-character URL returning HTTP 400 with `originalUrl must be 2048 characters or fewer.` in `src/test/java/com/example/url_shortner/controller/CreateAndRedirectIntegrationTest.java`.
- [ ] T008 [US1] Add rate-limit integration tests for the 20-per-minute default, configuration override, 60-second counter expiry, HTTP 429 and `Retry-After`, independent client keys, redirects/stats bypass, and allowed creation plus warning logging during Redis outage in `src/test/java/com/example/url_shortner/ratelimit/CreationRateLimitIntegrationTest.java`.

### Implementation for User Story 1

- [ ] T009 [US1] Implement a shared Redis request counter for link creation only, initially configurable as 20 requests per minute per client IP in `src/main/resources/application.yaml`, with a fixed 60-second expiry starting on the first request, `Retry-After` on HTTP 429, socket-peer IP by default (forwarded headers only from a trusted proxy), and allow creation plus log a warning when Redis is unavailable in `src/main/java/com/example/url_shortner/ratelimit/CreationRateLimitFilter.java`, `src/main/java/com/example/url_shortner/config/RateLimitConfig.java`, `src/main/java/com/example/url_shortner/exceptionhandler/GlobalExceptionHandler.java`, and `src/main/resources/application.yaml`; cite `specs/001-url-shortener-v1/data-model.md` Creation rate-limit counter.
- [ ] T010 [US1] Preserve the existing unique mapping, map generated create/redirect data without changing link IDs, codes, destinations, or creation times, and keep links non-expiring in v1; reject URLs over 2048 characters with HTTP 400 and `originalUrl must be 2048 characters or fewer.` in `src/main/java/com/example/url_shortner/service/UrlService.java`, `src/main/java/com/example/url_shortner/mapper/LinkMapper.java`, and `src/main/java/com/example/url_shortner/exceptionhandler/GlobalExceptionHandler.java`; cite `specs/001-url-shortener-v1/data-model.md` Short Link.id, Short Link.shortCode, Short Link.originalUrl, and Short Link.createdAt.

**Checkpoint**: Public create and redirect contracts pass independently, and only link creation is rate-limited.

---

## Phase 4: User Story 3 - Keep redirects dependable and responsive (Priority: P1)

**Goal**: Resolve redirects through a 24-hour cache-aside path and keep valid redirects working when Redis or Kafka is unavailable.

**Independent Test**: Verify a cold lookup populates Redis, a repeated lookup avoids PostgreSQL, expiry reloads from PostgreSQL, and redirects still work with Redis or Kafka stopped; measure the documented reference load.

### Tests for User Story 3

- [ ] T011 [P] [US3] Add cache unit tests for lookup, population, fixed expiration, and cache exception fallback in `src/test/java/com/example/url_shortner/cache/LinkLookupCacheTest.java`; cite `specs/001-url-shortener-v1/data-model.md` Link cache entry.Key, Link cache entry.Value, and Link cache entry.TTL.
- [ ] T012 [US3] Add Redis Testcontainers tests for cache miss/hit, 24-hour TTL, and PostgreSQL fallback while Redis is unavailable in `src/test/java/com/example/url_shortner/cache/LinkLookupCacheIntegrationTest.java`; cite `specs/001-url-shortener-v1/data-model.md` Link cache entry.Key, Link cache entry.Value, and Link cache entry.TTL.
- [ ] T013 [US3] Add Embedded Kafka tests for click persistence and Kafka send failure while asserting the redirect remains 302 with the correct destination in `src/test/java/com/example/url_shortner/kafka/ClickAnalyticsOutageIntegrationTest.java`; cite `specs/001-url-shortener-v1/data-model.md` Click.linkId, Click.clickedAt, and Click.referrerOrigin.

### Implementation for User Story 3

- [ ] T014 [US3] Implement a cache-aside redirect lookup in `src/main/java/com/example/url_shortner/config/CacheConfig.java`, `src/main/java/com/example/url_shortner/service/LinkLookupCache.java`, `src/main/java/com/example/url_shortner/service/UrlService.java`, and `src/main/resources/application.yaml`: use key `link:{shortCode}`, value containing only link ID, code, and original URL, and a fixed 24-hour TTL; fall back to PostgreSQL on Redis failure. Cite `specs/001-url-shortener-v1/data-model.md` Link cache entry.Key, Link cache entry.Value, and Link cache entry.TTL.
- [ ] T015 [US3] Bound Kafka producer enqueue blocking, handle synchronous and asynchronous send errors without waiting for acknowledgement, and preserve the destination response in `src/main/java/com/example/url_shortner/kafka/ClickEventProducer.java` and `src/main/resources/application.yaml`; cite `specs/001-url-shortener-v1/data-model.md` Click.linkId, Click.clickedAt, and Click.referrerOrigin.
- [ ] T016 [US3] Add a repeatable k6 redirect workload with warm-cache, cold-cache, and dependency-outage profiles and p95/error thresholds in `scripts/performance/redirect.js`.

**Checkpoint**: Cache and Kafka outages do not change valid destinations; the cache-hit path and reference latency are measurable.

---

## Phase 5: User Story 2 - Understand link activity (Priority: P2)

**Goal**: Expose public, origin-only statistics with newest-first paginated click history while preserving historical click records.

**Independent Test**: Record clicks with absent, valid, and sensitive-path referrers; verify totals, origin groups, timestamp/origin pages, stable page boundaries, and 404 for unknown links without authentication.

### Tests for User Story 2

- [ ] T017 [P] [US2] Add referrer normalization unit tests for absent, malformed, unsupported, default-port, and path/query/fragment inputs in `src/test/java/com/example/url_shortner/service/ReferrerOriginNormalizerTest.java`; assert only `Click.referrerOrigin` values described in `specs/001-url-shortener-v1/data-model.md` are retained.
- [ ] T018 [P] [US2] Add public stats API tests for totals, `direct` grouping, origin-only values, newest-first pages, cursor continuation, and unknown-code 404 in `src/test/java/com/example/url_shortner/controller/StatsPaginationIntegrationTest.java`.
- [ ] T019 [US2] Add Flyway integration tests that initialize a fresh database from V1, baseline an existing database at V1, and verify V2 normalization preserves click IDs, link IDs, and timestamps while clearing invalid refs in `src/test/java/com/example/url_shortner/repository/ReferrerMigrationIntegrationTest.java`; cite `specs/001-url-shortener-v1/data-model.md` Click.id, Click.linkId, Click.clickedAt, and Click.referrerOrigin.

### Implementation for User Story 2

- [ ] T020 [US2] Implement shared origin parsing and normalize before Kafka publication and again before persistence; persist unusable values as `NULL`, enforce the modeled maximum length, and expose missing values as `direct` in `src/main/java/com/example/url_shortner/service/ReferrerOriginNormalizer.java`, `src/main/java/com/example/url_shortner/kafka/ClickEventProducer.java`, `src/main/java/com/example/url_shortner/kafka/ClickEventConsumer.java`, and `src/main/java/com/example/url_shortner/mapper/LinkMapper.java`; cite `specs/001-url-shortener-v1/data-model.md` Click.id, Click.linkId, Click.clickedAt, and Click.referrerOrigin.
- [ ] T021 [US2] Add Flyway with PostgreSQL support in `pom.xml`, switch `src/main/resources/application.yaml` to Hibernate schema validation, and use `src/main/resources/db/migration/`: add `V1__initial_schema.sql` for fresh databases, document backing up and baselining existing databases at V1, then add `V2__normalize_click_referrers.sql` to normalize existing referrers and create `(link_id, clicked_at DESC, id DESC)`. Define the V1 schema from `specs/001-url-shortener-v1/data-model.md` Short Link.id, Short Link.shortCode, Short Link.originalUrl, Short Link.createdAt, Click.id, Click.linkId, Click.clickedAt, and Click.referrerOrigin; preserve existing click IDs, link IDs, and timestamps in V2.
- [ ] T022 [US2] Implement newest-first keyset click-history retrieval and cursor response mapping in `src/main/java/com/example/url_shortner/repository/ClickRepository.java`, `src/main/java/com/example/url_shortner/service/UrlService.java`, `src/main/java/com/example/url_shortner/controller/UrlController.java`, and `src/main/java/com/example/url_shortner/mapper/LinkMapper.java`; honor `specs/001-url-shortener-v1/data-model.md` Click.clickedAt and Click.id ordering and Click.linkId relationship.

**Checkpoint**: Public stats return stable pages and origin-only analytics, and the migration retains existing analytics records.

---

## Phase 6: User Story 4 - Operate and maintain the service (Priority: P3)

**Goal**: Let maintainers start the service, inspect safe health status, run automated checks, and understand design decisions and measured performance.

**Independent Test**: Follow the README from a clean local setup, exercise documented endpoints, run the automated suite, and reproduce the stated latency measurement.

### Tests for User Story 4

- [ ] T023 [US4] Add health endpoint tests verifying status visibility and that dependency/configuration details stay hidden in `src/test/java/com/example/url_shortner/controller/HealthEndpointTest.java`.

### Implementation for User Story 4

- [ ] T024 [US4] Configure Spring Boot Actuator health/liveness/readiness in `pom.xml` and `src/main/resources/application.yaml`, requiring PostgreSQL while treating Redis and Kafka as optional dependencies for redirect readiness.
- [ ] T025 [US4] Add an app Dockerfile and `compose.app.yaml` overlay with app health check and restart policy; add dependency checks/restart policies in `compose.yaml` without changing the Maven/IDE development workflow.
- [ ] T026 [US4] Write `README.md` and `docs/design.md` with startup instructions, endpoints, environment variables, current limitations, and design decisions; include the exact required sentence: “Statistics are public by design, matching the open-access requirement. Referrers are stored as origins only.”
- [ ] T027 [US4] Run the documented automated test suite and follow `specs/001-url-shortener-v1/quickstart.md`; record the test environment and results in `README.md`.
- [ ] T028 [US4] Review changed Java files under `src/main/java/com/example/url_shortner/` for concise comments on class/method responsibilities and non-obvious cache, privacy, and failure behavior; remove comments that only restate code.

**Checkpoint**: A maintainer can follow the docs, run checks, inspect health safely, and repeat the latency measurement.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Reconcile scale claims with the agreed click-retention policy and confirm the complete feature documentation is consistent.

- [ ] T029 Recalculate and document storage growth for lifetime click retention at the stated redirect volume in `README.md` and `docs/design.md`, and reconcile it with the earlier 1.4 GB/2 GB estimate.
- [ ] T030 Measure redirects with k6 at about 39 requests per second and at a higher burst; record workload, error rate, and p95 against the 100 ms target in `scripts/performance/redirect.js` and `README.md`.
- [ ] T031 Load 10 million valid link rows into an isolated test database using `scripts/performance/capacity-check.sql` (for example, with PostgreSQL `generate_series`), measure application lookup and create times with `scripts/performance/capacity-check.ps1`, and record table size and results in `README.md`; generate values that satisfy `specs/001-url-shortener-v1/data-model.md` Short Link.id, Short Link.shortCode, Short Link.originalUrl, and Short Link.createdAt.
- [ ] T032 Add an uptime check that polls `GET /actuator/health` and records timestamped failures in `scripts/operations/uptime-check.ps1`; document scheduling, failure accounting, and the approximately 43-minute monthly downtime budget for 99.9% availability in `README.md` and `docs/design.md`.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: Adds test and generation tooling; no application feature work depends on existing test classes.
- **Foundational (Phase 2)**: Depends on Setup; protects the current API contract, adapts the existing controllers and mapper to generated types, and adds shared Redis infrastructure. It blocks story work that depends on generated models or Redis.
- **User Stories (Phases 3–6)**: Depend on the Foundation. Complete each phase's tests before its implementation tasks.
- **Polish (Phase 7)**: Depends on the story deliverables because load, capacity, and availability measurements depend on the completed service and operational endpoints.

### User Story Dependencies

- **US1 (P1)**: Can proceed after Foundation; no dependency on analytics pagination.
- **US2 (P2)**: Can proceed after Foundation; uses the existing Kafka click path and adds the specified origin/pagination behavior.
- **US3 (P1)**: Can proceed after Foundation; cache fallback and analytics outage behavior build on the existing URL service and producer.
- **US4 (P3)**: Operational documentation can proceed after the preceding stories provide final configuration and measured outcomes. Health tests/configuration can proceed after Foundation.

### Parallel Opportunities

- T003 can run in parallel with other test-only work after T001 because it characterizes the current API.
- In US1, T006 and T007 can be developed in parallel; T008 follows the Redis test infrastructure from T005.
- In US2, T017 and T018 can be developed in parallel; T019 depends on a database-backed test setup.
- In US3, T011 and T013 can be developed in parallel; T012 needs Redis test infrastructure from T005.
- US1 and US3 have the same P1 priority and can proceed in parallel after Foundation if separate contributors own their files. US2 can also proceed independently after Foundation, with possible shared-file coordination for `UrlService.java` and `LinkMapper.java`.

## Parallel Example: User Story 2

```text
Task: T017 Referrer normalization unit tests in src/test/java/com/example/url_shortner/service/ReferrerOriginNormalizerTest.java
Task: T018 Stats pagination API tests in src/test/java/com/example/url_shortner/controller/StatsPaginationIntegrationTest.java
```

## Implementation Strategy

### MVP First

1. Complete Setup and Foundational phases, including OpenAPI generation and existing API contract protection.
2. Complete US1 to preserve public create/redirect behavior and add creation-only rate limiting.
3. Validate US1 independently before proceeding.

### Incremental Delivery

1. Add US3 cache and Kafka resilience for dependable redirects.
2. Add US2 origin-only analytics and paginated history.
3. Complete US4 health, operations, documentation, and measured performance reporting.
4. Run final quickstart and all automated tests.

## Notes

- Every task follows `- [ ] T### [P?] [US#?] action with file path` format.
- `[P]` marks work that can be done independently in different files.
- Story labels map directly to `spec.md` user stories.
- The OpenAPI contract generates interfaces and public models; handwritten controllers and `LinkMapper` remain application code.
- Generated files under `target/generated-sources/openapi` are build output and must not be edited or committed.
- Commit after each task or logical group and stop at story checkpoints for independent validation.
