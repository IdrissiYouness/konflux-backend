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

The API currently provides the M0 health endpoint. Authentication, migrations, and business routes arrive in later milestones.
