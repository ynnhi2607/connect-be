# ADR-0001: Modular monolith split into `core` and `api` build modules

- Status: accepted (revised 2026-12-16)
- Date: 2026-12-15

## Context

The original code had Gradle modules `api` and `core`, but controllers lived in both and nothing
stopped any class from using any other. The product will grow into identity, community, messaging,
realtime, streaming and voice concerns, developed by one person, and phase 3 needs background roles
(outbox relay, fan-out worker) that should not carry a web stack.

## Decision

- **Gradle modules by role**, enforced by the compiler:
  - `core`: business logic organised **by feature** (`identity`, later `community`, `messaging`, …)
    plus an open `shared` package. It has no web dependency, so services cannot touch HTTP types.
    Flyway migrations live here with the model they describe.
  - `api`: the Spring Boot application exposing `core` over HTTP: controllers per feature,
    security (sessions, OIDC), error mapping, OpenAPI.
  - `worker` (phase 3): relay and consumers, depending on `core` only.
- **Inside `core`, each feature package is an application module** (Spring Modulith). Its root
  package holds the public services; `dto` and `exception` are named interfaces; `model` and
  `repository` are internal. `ApplicationModules.verify()` fails the build on access to another
  module's internals or on cycles. The `api` layer uses the same public surface (services, DTOs,
  exceptions), never repositories or entities.
- Feature layout inside `core` follows the familiar `dto/ exception/ model/ repository/ XxxService` shape.
- Split into separately deployed services only when a measured need appears.

## Consequences

- Two complementary guards: Gradle keeps the web out of the domain; Modulith keeps features apart.
- A feature's HTTP endpoints and its services live in different modules (`api/…/identity` and
  `core/…/identity`), which is slightly more navigation in exchange for those guarantees.
- Module documentation (PlantUML) is generated into `core/build/spring-modulith-docs`.
