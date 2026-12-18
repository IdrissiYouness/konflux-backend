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

## Clerk development setup

Create a Clerk application and enable the sign-in methods you want to test. No Clerk secret key or signing key is needed by this backend: it verifies session JWTs using the instance's public JWKS endpoint.

1. In the Clerk Dashboard, open your development application's **API keys** page and copy the **Frontend API URL** (the `https://…clerk.accounts.dev` domain).
2. Set `CLERK_ISSUER` in `.env` to that Frontend API URL. Set `CLERK_JWKS_URL` to the same URL followed by `/.well-known/jwks.json`.
3. Leave `CLERK_AUDIENCE` empty for the default Clerk session token. Only set it if you later configure a matching `aud` claim in Clerk.
4. Restart with `docker compose up --build`.

Do not paste or commit Clerk secret keys, session tokens, or private signing keys. Expo sign-in UI and its publishable key are configured in the mobile app in a later integration milestone. The API currently exposes `/api/v1/me` and the group/invite endpoints; all except health and documentation require `Authorization: Bearer <Clerk session token>`.
