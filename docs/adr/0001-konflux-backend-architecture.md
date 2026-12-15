# ADR-0001: Konflux Backend Architecture and Data Model

**Date:** 2026-12-15  
**Status:** accepted  
**Deciders:** Konflux project owner

## Context

Konflux is an Expo mobile app whose current Zustand stores model users, groups, memberships, invites, availability, events, to-dos, plans, plan slots, and votes. The app is ready to replace mock-only state with a persistent API while keeping the backend in its own Git repository. The first goal is a locally runnable backend and repeatable GitHub Actions CI, with enough structure to support the existing group-planning workflow without introducing operational complexity.

## Decision

Build a Java 25 LTS, Spring Boot 4.2.0 modular monolith with Spring MVC, Spring Security resource-server JWT verification for Clerk session tokens, Spring Data JPA, and Flyway against PostgreSQL 18. Use Docker and Docker Compose for local repeatable builds and integration tests, with environment-based configuration and no committed secrets. Expose a versioned JSON REST API under `/api/v1` that preserves the relationships and behavior of the existing stores. Implement the relational model and workflow in [database-model.md](../database-model.md); follow the phases and Git plan in [backend-implementation-plan.md](../backend-implementation-plan.md).

Versions checked on 2026-12-15: Spring Boot 4.2.0 is the latest stable version and supports Java 17–27; Java 25 is LTS. PostgreSQL 18 is the selected major and 18.7 is the current patch for local/CI containers. Pin supported patch releases at implementation time and keep applying maintenance updates. References: [Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html), [Spring Boot releases](https://github.com/spring-projects/spring-boot/releases), [Adoptium support](https://adoptium.net/support/), and [PostgreSQL version policy](https://www.postgresql.org/support/versioning/).

## Accepted decisions

### Runtime and service architecture

- Use **Java 25 LTS** and **Spring Boot 4.2.0** with Maven Wrapper.
- Use **Spring MVC / blocking JPA**, not WebFlux. Keep one stateless modular monolith, organized by `identity`, `groups`, `availability`, `plans`, `calendar`, and `todos` features. Controllers translate HTTP; application services enforce rules and transactions; repositories handle persistence. Return DTOs rather than JPA entities.
- Use PostgreSQL **18** for all transactional business data. Use PostgreSQL 18.7 as the local and CI image as of this ADR. No NoSQL database, microservices, Redis, queue, or external API gateway is needed for the first implementation.
- Use Spring Data JPA/Hibernate with Flyway-managed SQL migrations. Hibernate validates the schema; it does not update shared databases automatically.
- Generate internal IDs as UUIDv7 in PostgreSQL. Map the authenticated Clerk `sub` to an internal `users.id` rather than using provider IDs as every foreign key.

### Authentication and privacy

- Clerk is the identity provider. The Expo app will use Clerk's Expo SDK and send its short-lived session token in `Authorization: Bearer ...`. The backend verifies the token signature through Clerk's instance JWKS and validates issuer, expiry, not-before, subject, and the configured audience/authorized-party claims that apply to the chosen Clerk token setup. It never trusts user IDs sent by the client for ownership or actions.
- The Clerk Expo authentication integration is part of later app wiring. Custom sign-in theming is explicitly deferred until the backend API and end-to-end flow are working.
- Availability visibility has the existing group preference values `hidden`, `busy_only`, `titles`, and `full`. A `hidden` member is unavailable for all proposed candidate slots; their private events and reason remain undisclosed.
- To-do visibility has exactly three values: `hidden`, `titleOnly`, and `public`. The accepted initial interpretation is owner-only, group title-only, or group-visible title/due-date/completion respectively. `public` is not world-readable.
- The API denies access by default and checks group membership, ownership, and visibility server-side. Local/dev and GitHub secrets are environment configuration, never source-controlled.

### Data and workflow behavior

- Memberships are the single source of truth for group membership. Todos are user-owned and independent of selected calendar days; their optional `due_date` does not make them block scheduling. Calendar events and recurring busy blocks do block availability according to stored intervals.
- Creating a proposal snapshots its eligible group members into `plan_participants`. A member joining later is not eligible to vote on that existing proposal; a later RSVP/acceptance feature is out of scope for this initial flow.
- The proposer is automatically recorded as available for all offered slots, matching the current store. Every eligible participant may select any number of slots, including zero. A replacement submission overwrites their previous selection.
- Only the proposal creator can confirm, and only while the proposal is voting. Confirmation selects one of that plan's slots that has at least one valid participant response; no additional majority threshold is introduced beyond the current store behavior.
- Confirmation is transactional. The calendar displays the confirmed plan slot as a calendar item; it does not duplicate the plan as a second `calendar_events` row.

### API and transport

- Use JSON REST at `/api/v1`, plural kebab-case resource paths, camelCase JSON fields, ISO 8601 UTC instants, and SQL dates for date-only values.
- Validate request DTOs, enforce business constraints in services, use transactions for multi-record actions, and return RFC 9457 Problem Details for errors. Use semantic HTTP statuses: `201` for creation, `400` for invalid input, `401` unauthenticated, `403` unauthorized, `404` missing, `409` invalid state/duplicate membership, and `429` rate limited.
- Keep the OpenAPI contract in the backend repository and update it with endpoint behavior. Lists use bounded cursor pagination when they can grow.
- The endpoint contract and call order live in the implementation plan. No GraphQL is required for the mobile app's current workflows.

### Docker, configuration, and CI

- Build an OCI container with a multi-stage Dockerfile: Maven/Java 25 build stage and a minimal Java 25 runtime stage, non-root runtime user, and no `.env` copied into the image.
- Provide `compose.yaml` for local PostgreSQL 18.7 plus the backend service, a named database volume, and a database health check. App container waits for database health. Developers may run the Java service directly against Compose PostgreSQL while bootstrapping.
- Commit `.env.example` with variable names and placeholders only. Ignore `.env` and local override files. Configure JDBC URL, database username/password, Clerk issuer/JWKS/audience settings, and port through environment variables. Production values will be configured in hosting secrets when hosting is selected.
- Use GitHub Actions on pull requests and pushes to `main` to build, run unit/integration tests against PostgreSQL 18.7, and build the Docker image. CI does not publish or deploy because there is no hosting target yet. The concrete workflow draft is in the implementation plan.

## Relational model summary

The accepted model is normalized around:

- `users`, `groups`, `group_memberships`, and `group_invites`;
- `calendar_events`, `todos`, and `weekly_busy_blocks`;
- `group_plans`, `plan_participants`, `plan_slots`, `plan_responses`, and `plan_response_slots`.

Use foreign keys, composite uniqueness, checks, and service transactions to prevent duplicate memberships/responses, invalid intervals, cross-plan slot voting, and confirmation of another plan's slot. The complete ER diagram and column rules are in [database-model.md](../database-model.md).

## Alternatives considered

### PostgreSQL relational model

- **Pros:** Native foreign keys and transactions fit membership, plan participation, voting, and confirmation; one database can serve the current app and scale vertically/horizontally before adding other systems.
- **Cons:** Requires schema migrations and deliberate query/index design.
- **Why selected:** The core data is relational and state changes must remain consistent across multiple related records.

### Document database as the primary store

- **Pros:** Flexible nested documents can make isolated screens quick to prototype.
- **Cons:** Memberships, voting, slot selections, and event ownership still have relationships; those constraints and transaction behavior would need additional application logic.
- **Why not:** It adds flexibility without solving a current requirement better than PostgreSQL.

### Spring WebFlux and reactive persistence

- **Pros:** Non-blocking request handling can help workloads with high concurrent I/O.
- **Cons:** Adds reactive complexity and would require a reactive persistence approach rather than the simpler JPA transaction model.
- **Why not:** The expected initial API load does not justify that complexity.

### Microservices and additional infrastructure

- **Pros:** Independent scaling and deployment boundaries for large organizations.
- **Cons:** Requires service discovery, distributed tracing, network failure handling, and multi-service data consistency.
- **Why not:** The initial product is one cohesive workflow and one developer-operated backend.

## Consequences

### Positive

- The backend mirrors the app's data and business workflow while moving identity and authorization to trusted server-side code.
- Database constraints and transactions protect core group-plan behavior from inconsistent client state.
- Docker Compose and PostgreSQL-backed CI make local setup and verification repeatable.
- Feature boundaries allow future additions without splitting the service prematurely.

### Trade-offs

- Spring Boot and relational migrations require more setup than a hosted document store.
- The team is responsible for operating the API and database once hosting is selected.
- The team must maintain a deliberate Clerk token configuration and map Clerk identities to internal users.

### Risks and mitigations

- **Availability data can disclose private schedules.** Compute candidate times server-side, treat hidden users as unavailable, return only slot times/counts, and test each visibility mode.
- **Concurrent vote or confirmation submissions can conflict.** Use transaction boundaries, uniqueness constraints, and a state/version check before confirming.
- **Library patch versions and container images change.** Recheck supported versions before scaffolding and update dependencies/images through CI-tested commits.
- **PostgreSQL image patch tag can age.** Keep major 18, update the minor patch regularly, and pin image digests for production when a deployment environment is selected.

## Implementation plan reference

Work proceeds in small pull requests using the branching, commit, and task breakdown in [backend-implementation-plan.md](../backend-implementation-plan.md). Start with backend bootstrap and repeatable CI, then implement vertical slices from group creation/join through plan confirmation and calendar display. Do not add Clerk theming to Expo until the backend flow is verified.

## References

- [Spring Boot 4.2 system requirements](https://docs.spring.io/spring-boot/system-requirements.html)
- [PostgreSQL version policy](https://www.postgresql.org/support/versioning/)
- [PostgreSQL 18 UUID functions](https://www.postgresql.org/docs/18/functions-uuid.html)
- [Clerk Expo Quickstart](https://clerk.com/docs/expo/getting-started/quickstart)
- [Clerk Expo `getToken`](https://clerk.com/docs/expo/reference/hooks/use-auth)
- [Clerk session token verification](https://clerk.com/docs/guides/sessions/manual-jwt-verification)
- [Spring Security JWT resource server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
