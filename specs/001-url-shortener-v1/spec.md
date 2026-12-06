# Feature Specification: URL Shortener v1

**Feature Branch**: Not created; no branch hook is configured

**Created**: 2026-12-06

**Status**: Ready for Planning

**Input**: User description: "Create the initial URL shortener specification from the agreed requirements. Review the existing implementation first, mark what already works, and focus the spec on remaining requirements: verify Kafka analytics and redirects during Kafka outage; add Redis cache-aside with a 24-hour TTL and database fallback; add tests and a README; measure redirect latency. Preserve the agreed API behavior, alias rules, analytics fields, no-expiration v1 policy, and scale and availability targets. Do not implement anything in this step."

## Clarifications

### Session 2026-12-06

- Q: Should anyone be able to view a link's full statistics without logging in? → A: Anyone can view full statistics without login. Store referrer origins only, and include the exact statement "Statistics are public by design, matching the open-access requirement. Referrers are stored as origins only." in the README and design document.
- Q: How long should individual click timestamps and referrer origins be retained? → A: Retain click records for the lifetime of the link; click records do not expire independently in v1.
- Q: Should v1 limit how often visitors can create links? → A: Apply a configurable limit to link creation only and return HTTP 429 when exceeded; this limit does not apply to redirects or statistics.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Create and use a short link (Priority: P1)

A visitor submits a valid long URL, optionally chooses an alias, receives a short URL, and can use it to reach the original destination. Creating and using links does not require an account.

**Why this priority**: Creating a working link is the core product value.

**Independent Test**: Create a link with and without a custom alias, then request each short URL and verify the original destination is reached.

**Acceptance Scenarios**:

1. **Given** a valid long URL and no alias, **When** a visitor creates a link, **Then** the system returns a short URL with a generated code of the configured fixed length (currently 7 characters).
2. **Given** a valid long URL and an unused valid alias, **When** a visitor creates a link, **Then** the returned short URL uses that alias.
3. **Given** an invalid alias or an alias already in use, **When** a visitor creates a link, **Then** the system reports a client error and does not create a second mapping.
4. **Given** a known short code, **When** a visitor opens it, **Then** the system redirects with HTTP 302 and a `Location` pointing to its original URL.
5. **Given** an unknown short code, **When** a visitor opens it, **Then** the system returns HTTP 404.
6. **Given** any create or redirect request, **When** it is made without credentials, **Then** the visitor can use the public service without being asked to log in.
7. **Given** a visitor has exceeded the configured link-creation limit, **When** they submit another creation request, **Then** the system returns HTTP 429 while redirects and statistics remain available.
8. **Given** a destination URL exceeds 2048 characters, **When** a visitor submits it, **Then** the system returns HTTP 400 with a clear validation message.
9. **Given** the limiter's Redis store is unavailable, **When** a visitor submits a valid creation request, **Then** creation is allowed and a warning is logged.

---

### User Story 2 - Understand link activity (Priority: P2)

A visitor requests public statistics for a short link and can understand how often it was used and the available click details without logging in.

**Why this priority**: Click analytics are an agreed product requirement and must reflect events recorded for the link.

**Independent Test**: Create a link, follow it from requests with and without a referrer, wait for analytics processing, and inspect the statistics response.

**Acceptance Scenarios**:

1. **Given** a known short code with recorded clicks, **When** a visitor requests its statistics, **Then** the response includes the total click count and referrer analytics, with missing referrers represented as `direct`.
2. **Given** recorded clicks, **When** a visitor requests statistics, **Then** the response includes a paginated list of individual click timestamps and referrers, ordered newest first.
3. **Given** an unknown short code, **When** a visitor requests statistics, **Then** the system returns HTTP 404.
4. **Given** a known short code, **When** anyone requests its statistics without credentials, **Then** the system returns the public statistics.
5. **Given** a click with a referrer containing a path, query, or fragment, **When** its analytics are stored and displayed, **Then** only the referrer's origin is retained and shown.

---

### User Story 3 - Keep redirects dependable and responsive (Priority: P1)

A visitor can follow a valid short link promptly even when an optional cache or analytics service is unavailable.

**Why this priority**: A short link must continue to lead to its durable destination, and the redirect is the latency-sensitive user action.

**Independent Test**: Compare cold and repeated redirects, then repeat while the cache and analytics service are unavailable. Verify destination correctness, response status, and latency.

**Acceptance Scenarios**:

1. **Given** a link not present in the cache, **When** a visitor follows it, **Then** the system resolves the durable mapping and makes it available to later redirects for up to 24 hours.
2. **Given** a cached mapping, **When** the same link is followed again while the cache entry is valid, **Then** the redirect uses the cached mapping.
3. **Given** the cache is unavailable, **When** a visitor follows a known link, **Then** the system resolves the destination from durable storage and redirects correctly.
4. **Given** analytics processing is unavailable, **When** a visitor follows a known link, **Then** the redirect still reaches the original destination. A click event that cannot be published during the outage may be lost and is not queued for later retry in v1.
5. **Given** the documented reference load, **When** redirects are measured, **Then** the latency target in Success Criteria is met.

---

### User Story 4 - Operate and maintain the service (Priority: P3)

A maintainer can run the service, understand its API and configuration, and make changes with automated checks that protect existing behavior.

**Why this priority**: Clear run instructions and repeatable tests make the existing implementation safer to extend.

**Independent Test**: A maintainer follows the README in a clean environment and runs the documented automated test suite, including the create-and-redirect integration test.

**Acceptance Scenarios**:

1. **Given** the project prerequisites and environment variables, **When** a maintainer follows the README, **Then** they can start the services and exercise the documented endpoints.
2. **Given** a change to URL creation or redirects, **When** the automated checks run, **Then** unit tests and an integration test cover the affected behavior.

### Edge Cases

- Alias is shorter than 3 or longer than 20 characters, contains disallowed characters, or conflicts with an existing code.
- A generated code collides with an existing code, including a collision at save time.
- The destination URL is missing, malformed, or uses a scheme other than HTTP or HTTPS.
- The destination URL exceeds 2048 characters.
- The requested short code does not exist.
- The click has no referrer.
- The referrer is malformed or contains sensitive path, query, or fragment data.
- The cache is cold, expired, or unavailable.
- Kafka is stopped or cannot accept a click event.
- Analytics processing is delayed while a visitor requests statistics.
- The service approaches its link-count, redirect-volume, latency, or availability targets.
- A visitor exceeds the configured link-creation rate limit.
- The limiter's Redis store is unavailable during link creation.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The system MUST allow any visitor to create and use short links without login.
- **FR-002**: The system MUST accept valid HTTP or HTTPS destination URLs up to 2048 characters. It MUST reject invalid, missing, or longer destinations with HTTP 400 and a clear validation message. For a URL exceeding the length limit, the response message MUST be `originalUrl must be 2048 characters or fewer.`
- **FR-003**: The system MUST allow an optional custom alias from 3 through 20 characters. Valid characters are ASCII letters, digits, `_`, and `-`. Invalid aliases MUST return HTTP 400, and an alias already in use MUST return HTTP 409.
- **FR-004**: When no custom alias is provided, the system MUST generate a unique fixed-length code between 6 and 7 characters. The existing implementation uses 7 characters.
- **FR-005**: Link creation MUST preserve the current `POST /api/urls` contract and return HTTP 201 on success.
- **FR-006**: Opening `GET /{shortCode}` for a known link MUST return HTTP 302 with a `Location` header containing the original URL. An unknown code MUST return HTTP 404.
- **FR-007**: Links MUST NOT expire in v1. Automatic cleanup of never-clicked or inactive links is out of scope for v1.
- **FR-008**: The statistics endpoint MUST preserve the current `GET /api/urls/{shortCode}/stats` contract and report total clicks and referrer analytics. The endpoint MUST represent a missing or unusable referrer as `direct`.
- **FR-009**: The statistics endpoint MUST expose individual click timestamps and referrers in a paginated list ordered newest first, in addition to total clicks and referrer counts.
- **FR-010**: The system MUST allow anyone to view a link's full statistics without logging in.
- **FR-011**: The system MUST record click timestamps and referrer origins for analytics. It MUST NOT store or expose referrer paths, queries, or fragments. Referrer analytics MUST group by origin. Device analytics are out of scope.
- **FR-012**: The redirect path MUST use a cache with a 24-hour time-to-live for link mappings. Cache misses MUST resolve from durable storage and populate the cache. If the cache is unavailable, the system MUST fall back to durable storage.
- **FR-013**: Repeated redirects for a valid cached link MUST avoid a durable-storage lookup while the cache entry remains valid.
- **FR-014**: Click events MUST be processed asynchronously so analytics processing is not a prerequisite for resolving the destination. A click during analytics-service downtime MUST NOT prevent the redirect. Events that cannot be published while analytics processing is unavailable MAY be lost in v1 and do not require queuing or retry.
- **FR-015**: The system MUST maintain a durable, unique mapping for each created short code and its original URL.
- **FR-016**: The project MUST provide unit tests for URL service behavior and at least one integration test covering link creation and redirection.
- **FR-017**: The project MUST provide a README and design document with startup instructions, endpoints, environment variables, and documented design decisions. Both documents MUST include exactly this statement: "Statistics are public by design, matching the open-access requirement. Referrers are stored as origins only."
- **FR-018**: The project MUST include a repeatable method to measure redirect latency and document the measured result and test conditions in the README.
- **FR-019**: Click records MUST be retained for the lifetime of their link and MUST NOT expire independently in v1.
- **FR-020**: Link creation MUST enforce a configurable request limit, initially 20 requests per minute per client IP, configured in `application.yaml`, and return HTTP 429 when that limit is exceeded. This limit MUST NOT apply to redirects or statistics. If the limiter's Redis store is unavailable, creation is allowed and a warning is logged.

### Key Entities *(include if feature involves data)*

- **Short Link**: A unique short code mapped to an original URL, with its creation time and lifecycle status. Links do not expire in v1.
- **Click**: An interaction with a short link, including its timestamp and optional referrer origin. A click record is retained for the lifetime of its link. Missing or unusable referrers are reported as `direct`; device details are not collected.

## Current Implementation Baseline

Status reflects the user's reported local observations and source review; it is not a fresh runtime test.

- **[Done per user report]** URL creation returned HTTP 201; redirects and the statistics endpoint work; click recording and referrer aggregation were exercised.
- **[Present in source]** Generated codes are 7 characters; aliases enforce 3-20 characters and the allowed character set; duplicate codes are protected by a unique database constraint; unknown codes produce 404; redirects use 302 with `Location`; the statistics endpoint has no authentication check; there is no link-expiration logic.
- **[Needs verification]** Click timestamps are stored, but the statistics response currently exposes total clicks and counts by referrer, not per-click timestamps. Referrers are currently stored as full values (up to 255 characters), not origins only.
- **[Needs runtime verification]** Kafka producer/consumer/topic code exists, but the end-to-end persistence path and behavior with Kafka stopped have not been verified in this review. Producer send failures are logged and swallowed; configured producer blocking may still delay a redirect.
- **[Not implemented]** Redis cache, cache fallback behavior, unit/integration coverage for the product flows, and a project README with the requested operational and measurement information.
- **[Not measured]** 10M-link capacity, 100M redirects per month, 99.9% availability, and the approximately 100 ms redirect target.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The service retains at least 10 million unique link mappings without code reuse or mapping loss. A repeatable capacity check loads 10 million links into an isolated test database and records lookup time, create time, and table size.
- **SC-002**: The service handles a monthly volume of 100 million redirects, approximately 39 redirects per second on average, under the documented reference test profile; the load test also records a higher-burst result.
- **SC-003**: At least 99.9% of monthly service time is available for valid link redirects. A documented uptime check records health-check failures; calculate monthly downtime against the 99.9% target (about 43 minutes in a 30-day month).
- **SC-004**: At least 95% of redirects complete in under 100 ms under the documented reference load. The percentile and load profile are planning assumptions to make the approximate target measurable.
- **SC-005**: A known link redirects to its original URL after a cache miss, on a valid cache hit, and when the cache is unavailable.
- **SC-006**: Stopping analytics processing does not change the destination or prevent a valid link from redirecting.
- **SC-007**: For an available analytics service, the statistics total, referrer-origin results, and paginated timestamp/origin records agree with the click events persisted for the link after processing has caught up.
- **SC-008**: The required unit and integration tests pass, and the README lets a maintainer start the project and reproduce the documented latency measurement.
- **SC-009**: Statistics can be viewed without credentials, and stored or returned referrer data contains no path, query, or fragment.
- **SC-010**: Every click record remains available for statistics for as long as its link exists.
- **SC-011**: Requests exceeding the configured link-creation limit receive HTTP 429, while redirect and statistics requests remain available.

## Assumptions

- The existing HTTP paths and status codes are externally visible product contracts and remain unchanged.
- Seven characters is the selected fixed length for generated codes, matching the current implementation and the agreed 6-7 character range.
- Alias matching remains case-sensitive as in the current database behavior. No reserved-word list is introduced without an explicit requirement.
- Analytics are best-effort during Kafka outages. Redirects continue, but click events that could not be published may be lost in v1.
- Click records have no separate retention limit in v1 and remain for the lifetime of their link.
- A referrer origin consists of its scheme, host, and non-default port. Missing or unusable referrers are grouped as `direct`.
- Per-click statistics use pagination and newest-first ordering; the plan can set the page size and pagination mechanism.
- Link creation is rate-limited at an initial configurable default of 20 requests per minute per client IP; if the Redis store is unavailable, creation is allowed and a warning is logged.
- The approximate 100 ms latency target is evaluated at the 95th percentile under a documented workload averaging 39 redirects per second. The plan should make the test profile and environment explicit.
- Link creation, redirects, and statistics are public without login. Device analytics and automatic link cleanup are out of scope for v1.
- Redis is the agreed cache technology; PostgreSQL remains the durable source of link mappings, and Kafka remains the asynchronous click-processing technology.

