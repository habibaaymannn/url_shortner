# Quickstart: URL Shortener v1 Validation

This guide describes checks to run after implementation. It does not claim that the current project already passes them.

## Prerequisites

- Java 21
- Docker with Docker Compose
- Maven Wrapper (`mvnw.cmd` on Windows)
- OpenAPI Generator runs automatically during Maven's `generate-sources` phase; generated API interfaces and models are written under `target/generated-sources/openapi`.
- k6 for the redirect load measurement

## Start the services

For development with the app running through Maven or the IDE, start PostgreSQL, Kafka, and Redis:

```powershell
docker compose up -d postgres kafka redis
```

Set the documented environment variables, then start the Spring Boot application:

```powershell
.\mvnw.cmd spring-boot:run
```

For a full local Compose run, use the app overlay, which builds the application container and applies its restart and readiness policies:

```powershell
docker compose -f compose.yaml -f compose.app.yaml up --build
```

Flyway applies versioned migrations from `src/main/resources/db/migration` at startup. Back up and baseline an existing database at the documented schema version before enabling Flyway; verify the baseline and click-referrer migration preserve all links, click IDs, link IDs, and timestamps.

Check the minimal health response at `GET /actuator/health`. It must not expose dependency or configuration details.

## Verify link creation and redirects

Create a generated-code link:

```powershell
curl.exe -i -X POST http://localhost:8080/api/urls -H "Content-Type: application/json" -d '{"originalUrl":"https://example.com/page"}'
```

Expected: HTTP 201 and a short code of seven characters. Save the returned `shortUrl`.

Open the short URL without following the redirect automatically:

```powershell
curl.exe -i http://localhost:8080/{shortCode}
```

Expected: HTTP 302 and a `Location` header containing the original URL. An unknown code must return HTTP 404.

Repeat creation with a valid alias, then verify an invalid alias returns HTTP 400 and a duplicate alias returns HTTP 409. Create requests above the configured per-IP limit must return HTTP 429 with `Retry-After`; redirect and statistics requests must remain available.

## Verify public stats and origin privacy

Send a redirect with a referrer containing a path and query:

```powershell
curl.exe -i -H "Referer: https://linkedin.com/in/person?token=example" http://localhost:8080/{shortCode}
```

After Kafka processing catches up, request `GET /api/urls/{shortCode}/stats` without credentials. Verify total clicks, counts grouped by `https://linkedin.com`, and a newest-first page of timestamps/origins. The path and query must not appear in the response or be retained in the database. Missing or unusable referrers appear as `direct`.

Use the `limit` and `cursor` query parameters to fetch subsequent pages. Verify no records repeat or disappear across page boundaries.

## Verify cache behavior and fallbacks

1. Clear or wait for the cache entry to expire, then follow a known short URL. Confirm it resolves from PostgreSQL and populates Redis.
2. Follow it again before the 24-hour TTL expires. Confirm the cached lookup avoids a PostgreSQL mapping query.
3. Stop Redis and follow the same link. Confirm the redirect still succeeds using PostgreSQL.
4. Restart Redis, allow the entry to expire in a test configuration, and confirm a database reload repopulates the cache.

## Verify Kafka behavior

- With Kafka available, create and redirect, then confirm the consumer persists the click time and normalized origin.
- Stop Kafka and repeat the redirect. It must still return HTTP 302 and the correct `Location`.
- Click events that could not be published during the outage may be absent from later statistics in v1.

## Run automated checks

Run unit and integration tests:

```powershell
.\mvnw.cmd test
```

Integration tests use PostgreSQL/Redis Testcontainers and Embedded Kafka. Docker must be available for container-backed tests.

The Maven build generates API interfaces and request/response models from `specs/001-url-shortener-v1/contracts/openapi.yaml`. The existing handwritten controllers implement those interfaces. Do not edit generated sources; update the OpenAPI contract and regenerate them instead. Existing public DTOs that duplicate generated models are removed or adapted during implementation, while genuinely internal service DTOs may remain.

## Measure redirect latency

Use the version-controlled k6 script and record the machine, Java version, container image versions, cache warm-up, request mix, error rate, throughput, and p95. Test a sustained 39 redirects/second reference workload and a separate burst profile. Run the profile at about 39 redirects per second and at a higher burst. The target is p95 below 100 ms with errors reported separately. Repeat with cold cache and Redis/Kafka unavailable. A short local run does not establish the 99.9% monthly availability target; use the documented uptime check for monthly accounting.

## Documentation statement

The README and design document must include exactly:

> Statistics are public by design, matching the open-access requirement. Referrers are stored as origins only.
