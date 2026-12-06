<!--
Sync Impact Report
Version change: blank template -> 1.0.0 (initial ratification)
Modified principles: none (initial constitution)
Added sections: Core Principles, Project Context, Development Workflow
Removed sections: none
Follow-up TODOs: Confirm original ratification date; specify the full product requirements and
current implementation gaps in the next feature specification.
-->

# URL Shortener Constitution

## Core Principles

### I. Requirements Define the Work
Every change MUST trace to an agreed project requirement or an approved maintenance need. Work
MUST stay within that scope, and speculative features MUST NOT be added. When an ambiguity could
change behavior, the agent MUST explain the alternatives and ask before choosing or implementing
one. Assumptions MUST be recorded in the relevant specification or plan.

### II. Keep Code Clean, Simple, and Maintainable
Code MUST use clear names, focused responsibilities, and straightforward control flow. New
abstractions, dependencies, and infrastructure MUST address a documented need. Changes MUST fit
the existing project structure unless an approved plan explains why it should change.

### III. Make the Codebase Easy to Follow
Classes, methods, important boundaries, and non-obvious logic MUST have concise comments when they
help maintainers understand responsibilities, intent, or constraints. Comments MUST make the flow
and decisions easier to track; they MUST NOT merely restate obvious code.

### IV. Verify Behavior with Automated Tests
New or changed behavior MUST have automated tests for expected results and relevant failure cases.
Bug fixes MUST include a regression test. Tests MUST cover persistence, HTTP, or messaging
boundaries when those boundaries affect the requirement. Relevant checks MUST be run, and any
check that cannot be run MUST be reported with the reason.

### V. Preserve Link Correctness and User Data
A created short code MUST remain uniquely mapped to its original URL unless an agreed requirement
changes that behavior. Persistence changes MUST preserve existing links and analytics unless
migration or deletion is explicitly required. Analytics failures MUST NOT change a valid link's
destination or prevent its redirect.

## Project Context

The current baseline is a Spring Boot URL shortener using PostgreSQL and Kafka. Feature work MUST
build on the reviewed implementation incrementally. Agreed product constraints include public
link creation and redirects without login, click analytics, and no link expiration in v1. Targets
for scale, availability, and redirect latency are project goals that MUST be specified and
verified; their presence in this constitution does not claim they are already met. Feature
specifications and plans MUST record detailed API behavior, code rules, analytics fields,
architecture choices, and remaining implementation work.

## Development Workflow

Each feature MUST have a specification with user scenarios and testable requirements before
planning. Plans MUST account for existing code and identify affected components, data, failure
behavior, and verification. Tasks MUST be small, reviewable, and traceable to requirements.
Implementation MUST follow approved tasks, run relevant checks, and report changed behavior and
verification evidence.

## Governance

This constitution applies to specifications, plans, tasks, implementation, and review. Amendments
MUST update the version and last-amended date and summarize their impact. Versioning follows
semantic versioning: MAJOR for incompatible principle or governance changes, MINOR for new or
materially expanded principles or sections, and PATCH for non-semantic clarifications. Reviews
MUST check compliance with these principles. Any conflict between a requirement and this
constitution MUST be documented and resolved before the conflicting work proceeds.

**Version**: 1.0.0 | **Ratified**: TODO(RATIFICATION_DATE): confirm original adoption date | **Last Amended**: 2026-12-06
