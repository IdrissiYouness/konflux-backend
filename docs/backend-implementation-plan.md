# Backend Implementation Plan

**Status:** Accepted execution plan under [ADR 0001](adr/0001-konflux-backend-architecture.md)  
**Repository:** `konflux-backend` (separate Git repository from the Expo app)

This plan is the starting point for a fresh implementation session. Read [ADR 0001](adr/0001-konflux-backend-architecture.md) first, then [database-model.md](database-model.md). Implement in small, buildable vertical slices; do not scaffold every endpoint before the app can connect to one tested API flow.

## 1. Delivery goal

Replace the relevant mock Zustand behavior with a locally runnable Spring Boot API backed by PostgreSQL and prove the core flow with two Clerk test users:

1. User A creates a group and a shareable invite.
2. User B joins the group from the invite.
3. User A proposes a plan and offers candidate slots.
4. Eligible members vote; a new member joining after the proposal is excluded from its participant snapshot.
5. User A reviews totals and confirms a slot with at least one valid vote.
6. Both members see the confirmed slot on their calendar.
7. Members can also create personal calendar events and independent to-dos.

The app can remain mock-driven while the API is built and tested. Expo Clerk integration and visual customization come after the backend flow works; do not block the backend on auth screen theming.

## 2. Build and repository conventions

- Spring Boot `4.2.0`, Java `25`, Maven Wrapper, Spring MVC, Bean Validation, Spring Security OAuth2 Resource Server, Spring Data JPA, PostgreSQL driver, Flyway, Actuator, springdoc OpenAPI, and test dependencies.
- Modular monolith by feature package: `identity`, `groups`, `availability`, `plans`, `calendar`, `todos`, and minimal `shared` configuration/errors.
- Use request/response DTOs and records. JPA entities stay internal. Use constructor injection, short transactional service methods, and repository projections for list/read views.
- Flyway owns schema changes. Hibernate uses `ddl-auto=validate`. Local and CI integration tests run on PostgreSQL 18, not H2.
- HTTP JSON property names are camelCase to match the Expo TypeScript models. IDs are strings containing backend UUIDv7 values. Instants are ISO 8601 UTC strings; due dates are `YYYY-MM-DD`.
- No external deployment target is selected. CI builds and tests only; the Docker image is built locally and in CI but is not published or deployed yet.

## 3. Suggested repository layout

```text
konflux-backend/
├── .github/workflows/backend-ci.yml
├── .gitignore
├── .env.example
├── Dockerfile
├── compose.yaml
├── mvnw, mvnw.cmd, .mvn/
├── pom.xml
├── openapi/konflux-v1.yaml
├── docs/
└── src/
    ├── main/java/app/konflux/
    │   ├── identity/
    │   ├── groups/
    │   ├── availability/
    │   ├── plans/
    │   ├── calendar/
    │   ├── todos/
    │   └── shared/
    ├── main/resources/
    │   ├── application.yml
    │   └── db/migration/
    └── test/java/app/konflux/
```

Keep feature code close together instead of creating generic layers that span the whole application. Each feature can contain `api`, `application`, `domain`, and `persistence` packages if it grows enough to benefit from those subdivisions.

## 4. Environment and local run conventions

Commit `.env.example`; each developer copies it to an ignored `.env` and replaces placeholders. Never commit `.env`, Clerk secret keys, signing keys, database passwords, or production tokens. Do not put the Clerk secret key or database credentials in the Expo app. Expo only receives its Clerk publishable key and the user's short-lived session token.

Suggested `.env.example` for local Compose:

```dotenv
POSTGRES_DB=konflux_dev
POSTGRES_USER=konflux
POSTGRES_PASSWORD=replace-with-a-local-password
API_PORT=8080
CLERK_ISSUER=https://your-clerk-frontend-api.example
CLERK_JWKS_URL=https://your-clerk-frontend-api.example/.well-known/jwks.json
CLERK_AUDIENCE=konflux-api
```

Use the actual Clerk Frontend API URL and token claims from the selected development instance. Configure the Clerk session JWT's audience for the API if the chosen token setup supports it; the backend must validate the expected issuer, signature, `exp`, `nbf`, `sub`, and configured audience. Clerk session tokens expose their issuer as the instance Frontend API URL and support verification through the instance JWKS. Validate this configuration with a real dev token before enabling authenticated endpoints.

Suggested `application.yml` shape:

```yaml
server:
  port: ${PORT:8080}

spring:
  datasource:
    url: ${SPRING_DATASOURCE_URL}
    username: ${SPRING_DATASOURCE_USERNAME}
    password: ${SPRING_DATASOURCE_PASSWORD}
  jpa:
    hibernate:
      ddl-auto: validate
  flyway:
    enabled: true
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: ${CLERK_ISSUER}
          jwk-set-uri: ${CLERK_JWKS_URL}
```

Add an audience validator in Spring Security when the Clerk token is configured with an audience. Keep JWT decoding and identity mapping behind a small `identity` adapter so the app doesn't depend on Clerk-specific claims throughout business logic.

## 5. Docker and Compose baseline

These are implementation templates, not checked-in runtime configuration yet. Recheck the upstream base-image patch tags before creating Docker files.

Suggested `compose.yaml`:

```yaml
services:
  db:
    image: postgres:18.7
    restart: unless-stopped
    environment:
      POSTGRES_DB: ${POSTGRES_DB:?Set POSTGRES_DB in .env}
      POSTGRES_USER: ${POSTGRES_USER:?Set POSTGRES_USER in .env}
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD:?Set POSTGRES_PASSWORD in .env}
    ports:
      - "5432:5432"
    volumes:
      - postgres-data:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U $${POSTGRES_USER} -d $${POSTGRES_DB}"]
      interval: 5s
      timeout: 5s
      retries: 10

  api:
    build: .
    restart: unless-stopped
    depends_on:
      db:
        condition: service_healthy
    environment:
      PORT: 8080
      SPRING_DATASOURCE_URL: jdbc:postgresql://db:5432/${POSTGRES_DB}
      SPRING_DATASOURCE_USERNAME: ${POSTGRES_USER}
      SPRING_DATASOURCE_PASSWORD: ${POSTGRES_PASSWORD}
      CLERK_ISSUER: ${CLERK_ISSUER:?Set CLERK_ISSUER in .env}
      CLERK_JWKS_URL: ${CLERK_JWKS_URL:?Set CLERK_JWKS_URL in .env}
      CLERK_AUDIENCE: ${CLERK_AUDIENCE:-konflux-api}
    ports:
      - "${API_PORT:-8080}:8080"

volumes:
  postgres-data:
```

Suggested multi-stage `Dockerfile` shape:

```dockerfile
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -ntp -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN groupadd --system app && useradd --system --gid app --uid 10001 app
COPY --from=build /workspace/target/*.jar /app/app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
```

The wrapper build in CI runs tests before the Docker build; `-DskipTests` in the image stage avoids running the same suite twice. Do not copy `.env` into the image. Production should pin base-image digests once a registry and deployment environment are chosen. Compose is for local development, not a production orchestration system.

Local commands after implementing the files:

```bash
cp .env.example .env
docker compose up --build
docker compose down
docker compose down -v # deletes local database data
```

## 6. REST API contract required for the current app

All routes are under `/api/v1`. Authenticated user identity comes only from the verified Clerk token, never a client-supplied `userId`/`ownerId`. Use plural resource paths, camelCase JSON, request DTO validation, and RFC 9457 Problem Details. `cursor` and bounded `limit` are used for lists that grow.

| Method and route | Behavior and relevant data |
| --- | --- |
| `GET /me` | Return or provision the caller's `users` profile from verified Clerk subject/claims. |
| `GET /groups?cursor=&limit=` | List only the caller's groups, membership visibility, summary counts, pending plan count, and next confirmed plan. |
| `POST /groups` | Create group, owner membership, and initial invite transactionally. Body: `{name, availabilityVisibility}`. Return group, membership, and invite/share code. |
| `GET /groups/{groupId}` | Return group and members/visibility fields permitted to the caller. Require active membership. |
| `POST /groups/{groupId}/invites` | Create an additional invite; return raw code once, store hash only. Owner/member invite permissions should be explicit in service checks. |
| `POST /group-memberships` | Join by `{inviteCode, availabilityVisibility}`. Reject invalid/expired/revoked invites and duplicate membership (`409`). |
| `PATCH /groups/{groupId}/members/me` | Update caller's own `availabilityVisibility`. |
| `GET /groups/{groupId}/members` | List permitted member summaries and participation counts. |
| `GET /me/availability/weekly-blocks` | Get caller's recurring busy blocks. |
| `PUT /me/availability/weekly-blocks` | Replace caller's weekly blocks with validated local weekday/minute intervals. |
| `POST /groups/{groupId}/plan-candidates` | Calculate candidate intervals from `{title, durationMinutes, fromDate, toDate}` using participant busy blocks, events, confirmed plans, and visibility rules. Return candidate IDs/instants, available count, and denominator only; never return private event details. |
| `POST /groups/{groupId}/plans` | Create plan from `{title, durationMinutes, searchFrom, searchUntil, slots:[{startsAt,endsAt}]}`. Revalidate all intervals and membership; snapshot participants; record proposer response selecting every offered slot. |
| `GET /groups/{groupId}/plans?status=&cursor=&limit=` | List plans visible to group members. |
| `GET /plans/{planId}` | Return plan, offered slots, per-slot counts, response progress, participant count, and confirmation state. Never reveal voters' individual choices. |
| `PUT /plans/{planId}/responses/me` | Replace caller's response with `{availableSlotIds:[...]}`. An empty array means the member responded that none works. Require participant eligibility and slot ownership. |
| `POST /plans/{planId}/confirmation` | Body `{slotId}`. Only creator, voting plan, own slot, at least one valid vote. Idempotency/state checks prevent double confirmation. |
| `GET /calendar-items?from=&to=` | Return the caller's personal events plus confirmed group plan slots in the range. Use a common view DTO with `sourceType` and `sourceId`; do not duplicate group plans in `calendar_events`. |
| `POST /calendar-events` | Create a caller-owned event: `{title, details, startsAt, endsAt, blocksAvailability}`. |
| `PATCH /calendar-events/{eventId}` | Update a caller-owned event. |
| `DELETE /calendar-events/{eventId}` | Delete a caller-owned event. |
| `GET /todos?status=&cursor=&limit=` | List caller-owned todos and only shared group todos visible under their visibility level. |
| `POST /todos` | Create caller-owned todo `{title, dueDate?, visibility}`; default incomplete. |
| `PATCH /todos/{todoId}` | Update title, optional due date, visibility, or completion state. |
| `DELETE /todos/{todoId}` | Delete caller-owned todo. |

### HTTP contract

- `200` reads and updates returning data; `201` create with `Location`; `204` delete.
- `400` malformed/invalid fields; `401` no valid Clerk token; `403` authenticated but disallowed; `404` no visible resource; `409` duplicate membership or invalid state transition; `429` rate limit.
- Error shape follows Problem Details: stable `type`, `title`, `status`, safe `detail`, and optional field errors. Never return SQL, stack traces, token values, invite secrets, or private event content.
- Keep OpenAPI in `openapi/konflux-v1.yaml`. Generate/review mobile TS API types from that contract later; do not hand-edit generated types.

## 7. Milestones and pull requests

Each milestone should leave the backend compiling, tests green, and migrations repeatable from an empty database.

### M0 — Bootstrap and repeatable local environment

- Generate Spring Boot 4.2.0 / Java 25 / Maven Wrapper skeleton with only required starters.
- Add `.gitignore`, `.env.example`, `application.yml`, PostgreSQL Compose service, Dockerfile, health/Actuator baseline, and CI workflow.
- Add a test that CI and local Compose can reach PostgreSQL; start with a minimal health endpoint.
- Pull request should prove `./mvnw verify`, migration startup, and `docker build`.

Suggested commits: `chore(backend): bootstrap Spring Boot service`; `chore(dev): add PostgreSQL compose and env template`; `ci: verify backend with PostgreSQL`.

### M1 — Database foundation and API rules

- Implement `V1__initial_schema.sql` for users, groups, memberships, invites, todos, calendar events, recurring availability, plans, participants, slots, responses, and response-slot selections.
- Add enums/check constraints, FKs/composite constraints, UUIDv7 defaults, timestamps, and query-aligned indexes from the database model.
- Configure Hibernate `validate`, common JSON naming/time formats, request validation, RFC 9457 error mapping, and OpenAPI document.
- Add repository integration tests against PostgreSQL and verify migration from empty DB.

Suggested commits: `feat(db): add core relational schema`; `feat(api): add validation and problem responses`; `docs(api): define v1 OpenAPI contract`.

### M2 — Clerk identity and group vertical slice

- Configure Spring Security bearer JWT validation with Clerk issuer and JWKS URL; validate signature, issuer, expiry, not-before, subject, and expected audience when configured.
- Create an internal user profile mapping by Clerk subject. Make authenticated identity available to service methods.
- Implement `/me`, group creation/list/detail, invite creation/acceptance, and current-user visibility update.
- Add service/controller tests for unauthenticated access, nonmember access, duplicate join, invite expiry/revocation, and valid membership.

Suggested commits: `feat(auth): verify Clerk session tokens`; `feat(groups): persist groups and memberships`; `feat(groups): create and accept hashed invites`.

### M3 — Availability and plan lifecycle

- Implement weekly availability read/replace, event-conflict reads, candidate calculation, and hidden-member exclusion from availability.
- Implement plan creation with eligible-participant snapshot and proposer auto-response; detail/results; response replacement; creator-only confirmation transaction.
- Add integration tests for slot/event overlap, hidden availability, no-vote response, late joiner exclusion, proposer vote, one response per member, confirmation constraints, and repeated confirmation.

Suggested commits: `feat(availability): calculate privacy-safe free slots`; `feat(plans): create proposals and snapshot voters`; `feat(plans): submit votes and confirm slots`.

### M4 — Calendar and to-dos

- Implement personal calendar-event CRUD and calendar-items date-range read model combining user events with confirmed plan slots.
- Implement todo CRUD, due date handling, completion, and exact visibility values `hidden`, `titleOnly`, `public`.
- Test no duplicate event on confirmation, timezone/date boundaries, owner-only writes, shared todo filtering, and that todos do not block candidate slots.

Suggested commits: `feat(calendar): serve events and confirmed plan slots`; `feat(todos): persist independent private tasks`.

### M5 — Real client flow and closeout

- Start with minimal Expo API adapter calls using Clerk `getToken()` for bearer auth; keep custom Clerk theming deferred.
- Replace each Zustand action/read one workflow at a time. Add loading, empty, retry, and error states. Remove fixed mock identity in backend-connected paths.
- Test two real development Clerk accounts through create → invite → join → propose → vote → confirm → calendar.
- Record any changed architectural choices in a superseding ADR. Do not deploy until the owner selects hosting and database region.

Suggested commits: `feat(app): connect group workflows to backend`; `feat(app): connect plan voting and confirmation`; `feat(app): connect calendar and todo data`.

## 8. Branching and commit strategy

Use **GitHub Flow** in this standalone backend repo:

- `main` is the protected, buildable branch. Create each short-lived branch from an up-to-date `main`; merge through a PR only after CI passes and review completes.
- Branch names: `chore/backend-bootstrap`, `feat/groups-api`, `feat/plan-voting`, `feat/calendar-events`, `fix/availability-overlap`, `docs/api-contract`.
- Keep a PR focused on one vertical slice and its tests/docs. Avoid a long-running `develop` branch or release branches for this early backend.
- Use Conventional Commit messages: `feat(groups): create group and owner membership`, `fix(plans): exclude late joiners from vote counts`, `test(availability): cover event overlap`, `ci: run PostgreSQL integration tests`, `docs(adr): record backend architecture`.
- Prefer one or more meaningful commits per PR; do not combine unrelated milestones into a large `backend initial` commit. The milestone suggestions above are starting commit subjects, not required exact history.
- Protect `main` with required PR review and the backend CI check once workflow is installed. Never force-push shared branches or commit secrets.

## 9. Basic GitHub Actions CI draft

Add as `.github/workflows/backend-ci.yml` in M0, after the Maven Wrapper exists. It builds/tests each PR and `main` push and verifies that the Docker image builds. It has no deploy or publish credentials. Recheck action major versions and pin full action SHAs in line with repository policy when creating the actual workflow.

```yaml
name: Backend CI

on:
  pull_request:
  push:
    branches: [main]
  workflow_dispatch:

permissions:
  contents: read

concurrency:
  group: backend-ci-${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true

jobs:
  verify:
    runs-on: ubuntu-latest
    timeout-minutes: 20
    services:
      postgres:
        image: postgres:18.7
        env:
          POSTGRES_DB: konflux_test
          POSTGRES_USER: konflux
          POSTGRES_PASSWORD: konflux_test
        ports:
          - 5432:5432
        options: >-
          --health-cmd "pg_isready -U konflux -d konflux_test"
          --health-interval 5s
          --health-timeout 5s
          --health-retries 10
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: "25"
          cache: maven
      - name: Verify Java service and migrations
        run: ./mvnw --batch-mode --no-transfer-progress verify
        env:
          SPRING_DATASOURCE_URL: jdbc:postgresql://localhost:5432/konflux_test
          SPRING_DATASOURCE_USERNAME: konflux
          SPRING_DATASOURCE_PASSWORD: konflux_test
          SPRING_PROFILES_ACTIVE: test
      - name: Build Docker image
        run: docker build --tag konflux-backend:${{ github.sha }} .
```

## 10. Acceptance checklist before connecting production app data

- [ ] Schema migrates from empty PostgreSQL and Hibernate validates it.
- [ ] No client-provided owner/user ID is trusted.
- [ ] Clerk dev session tokens are verified and two test users are distinguishable.
- [ ] Hidden availability never reports a member as available and leaks no event detail.
- [ ] Late joiners cannot vote on old proposals; proposer starts with every offered slot selected.
- [ ] Empty vote submission is recorded as a response; vote replacement works.
- [ ] Only creator can confirm a voting plan, and a confirmed plan appears once on calendar.
- [ ] To-do visibility accepts only `hidden`, `titleOnly`, `public`; due date is optional; todos never make a candidate slot unavailable.
- [ ] Compose setup and `./mvnw verify` work from a clean clone using only `.env.example` guidance.
- [ ] GitHub Actions passes on a PR and does not require hosting secrets.
