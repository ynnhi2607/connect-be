# ADR-0001: Modular monolith with verified module boundaries

- Status: accepted
- Date: 2026-12-15

## Context

The previous code split into Gradle modules `api` and `core` by technical layer: controllers lived in
both, and nothing stopped any class from using any other. The product will grow into identity,
community, messaging, realtime, streaming and voice concerns, developed by one person.

## Decision

- One deployable Spring Boot application, organised by **feature package** under `com.connect`
  (`identity`, later `community`, `messaging`, `realtime`, …) plus an open `shared` module.
- Each top-level package is an application module. Its top-level package is its public API; sub-packages
  (`domain`, `application`, `web`, `security`) are internal.
- Spring Modulith's `ApplicationModules.verify()` runs in the test suite and fails the build on access to
  another module's internals or on dependency cycles.
- Split into separate services only when a measured need appears (independent scaling, failure isolation),
  starting with roles run from the same artifact (relay, fan-out worker) in phase 3.

## Consequences

- Refactoring across modules is cheap and transactional; boundaries are still enforced by a test.
- Module documentation (PlantUML) is generated into `build/spring-modulith-docs`.
- Gradle multi-module builds are no longer needed for encapsulation.
