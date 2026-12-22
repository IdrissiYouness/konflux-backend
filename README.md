# Konflux Backend

This repository contains the Konflux backend. Start with the accepted architecture decision and follow the implementation plan before adding backend code.

1. [Accepted architecture ADR](docs/adr/0001-konflux-backend-architecture.md)
2. [Database model](docs/database-model.md)
3. [Implementation plan, commits, and branching](docs/backend-implementation-plan.md)

The Expo app is maintained in a separate repository. Backend changes should not require restructuring the mobile app.
# Konflux Backend

Spring Boot REST API for Konflux. Read the accepted [architecture ADR](docs/adr/0001-konflux-backend-architecture.md), [database model](docs/database-model.md), and [implementation plan](docs/backend-implementation-plan.md).

## Run locally

1. Install Docker Engine/Desktop with Compose and Java 25 if you want to run Maven outside Docker.
2. Copy `.env.example` to `.env` and adjust local values if needed.
3. Start the API and PostgreSQL: `docker compose up --build`.
4. Check the API: `curl http://localhost:8080/actuator/health` (expect `{"status":"UP"}`).
5. Check service state: `docker compose ps`; both `api` and `db` should show healthy.
6. Stop services with `docker compose down`. Use `docker compose down -v` only to delete local database data.

Run the backend integration tests against the Compose PostgreSQL service with `docker compose --profile test run --rm test`. This builds the Maven stage and runs `mvn verify`; it does not run Clerk network calls.

## Clerk development setup

Create a Clerk application and enable the sign-in methods you want to test. No Clerk secret key or signing key is needed by this backend: it verifies session JWTs using the instance's public JWKS endpoint.

1. In the Clerk Dashboard, open your development application's **API keys** page and copy the **Frontend API URL** (the `https://…clerk.accounts.dev` domain).
2. Set `CLERK_ISSUER` in `.env` to that Frontend API URL. Set `CLERK_JWKS_URL` to the same URL followed by `/.well-known/jwks.json`.
3. Leave `CLERK_AUDIENCE` empty for the default Clerk session token. Only set it if you later configure a matching `aud` claim in Clerk.
4. Restart with `docker compose up --build`.

Do not paste or commit Clerk secret keys, session tokens, or private signing keys. The API exposes profile, group/invite, availability, plan, calendar, and to-do endpoints; all except health and documentation require `Authorization: Bearer <Clerk session token>`.

## Availability and plans

- `GET/PUT /api/v1/me/availability/weekly-blocks` reads or replaces the caller's recurring busy blocks and IANA time zone.
- `POST /api/v1/groups/{groupId}/plan-candidates` returns at most ten candidate intervals, ranked by aggregate availability. It uses 60-minute candidate steps between 09:00 and 22:00 in the creator's time zone. A member using `hidden` is counted unavailable. Event details and member identities are not returned.
- `POST/GET /api/v1/groups/{groupId}/plans` creates and lists group plans. Creation snapshots current memberships and records the creator as available for every proposed slot. Listing is bounded and cursor-paginated.
- `GET /api/v1/plans/{planId}` returns vote totals and response progress, plus only the signed-in member's own selected slots.
- `PUT /api/v1/plans/{planId}/responses/me` replaces the current member's response. An empty list records that none of the offered slots works.
- `POST /api/v1/plans/{planId}/confirmation` lets the creator confirm a slot with at least one vote. Confirmation updates the plan state once.

## Calendar and to-dos

- `GET /api/v1/calendar-items?from=&to=` returns caller-owned calendar events and confirmed slots from groups the caller belongs to. It reads confirmed plans directly and does not create duplicate event rows.
- `POST /api/v1/calendar-events` creates a personal event. `PATCH /api/v1/calendar-events/{eventId}` updates one, and `DELETE` removes one. Writes are owner-only and all intervals require `endsAt > startsAt`.
- `GET /api/v1/todos?status=&cursor=&limit=` returns the caller's tasks and visibility-permitted tasks from their groups. `titleOnly` shares title only; `public` shares title, due date, and completion; `hidden` stays with the owner. Shared titles never expose completion through filtering.
- `POST /api/v1/todos` creates an independent task with an optional due date. `PATCH /api/v1/todos/{todoId}` updates the full task state (send `dueDate: null` to clear it), and `DELETE` removes it. Writes are owner-only and to-dos do not block plan availability.

Set a member's `timeZone` with the weekly blocks request, for example `Africa/Casablanca`. Weekday numbers use ISO order: Monday `1` through Sunday `7`. Weekly blocks for one day must not overlap.

Integration tests cover availability/plan lifecycle, calendar event ownership, confirmed-plan calendar reads, to-do visibility redaction, and cursor paging. Run them against PostgreSQL 18 with `docker compose --profile test run --build --rm test`.
