# Konflux Relational Database Model

**Status:** Accepted baseline under [ADR 0001](adr/0001-konflux-backend-architecture.md)  
**Database:** PostgreSQL 18 (use current 18.x patch; 18.7 checked 2026-12-15)

This is the first normalized schema for the current app workflow. It is intentionally relational because groups, memberships, plans, participants, votes, and selected slots have strong ownership and consistency rules. PostgreSQL is the sole source of truth for backend records; the Expo app may keep a client cache but does not decide authorization.

## Relationship diagram

```mermaid
erDiagram
    USERS {
        uuid id PK
        string clerk_user_id UK
        string display_name
        string avatar_url
        string time_zone
        timestamp created_at
        timestamp updated_at
    }
    GROUPS {
        uuid id PK
        string name
        uuid created_by FK
        timestamp created_at
        timestamp updated_at
    }
    GROUP_MEMBERSHIPS {
        uuid group_id PK, FK
        uuid user_id PK, FK
        string role
        string availability_visibility
        timestamp joined_at
    }
    GROUP_INVITES {
        uuid id PK
        uuid group_id FK
        uuid created_by FK
        string code_hash UK
        timestamp created_at
        timestamp expires_at
        timestamp revoked_at
    }
    CALENDAR_EVENTS {
        uuid id PK
        uuid owner_id FK
        string title
        string details
        timestamp starts_at
        timestamp ends_at
        boolean blocks_availability
        timestamp created_at
        timestamp updated_at
    }
    TODOS {
        uuid id PK
        uuid owner_id FK
        string title
        date due_date
        boolean is_completed
        string visibility
        timestamp created_at
        timestamp updated_at
    }
    WEEKLY_BUSY_BLOCKS {
        uuid id PK
        uuid user_id FK
        int weekday
        int starts_at_minute
        int ends_at_minute
        timestamp created_at
        timestamp updated_at
    }
    GROUP_PLANS {
        uuid id PK
        uuid group_id FK
        uuid created_by FK
        string title
        int duration_minutes
        date search_from
        date search_until
        string status
        uuid confirmed_slot_id
        timestamp created_at
        timestamp updated_at
    }
    PLAN_PARTICIPANTS {
        uuid plan_id PK, FK
        uuid user_id PK, FK
        timestamp added_at
    }
    PLAN_SLOTS {
        uuid id PK
        uuid plan_id FK
        timestamp starts_at
        timestamp ends_at
        timestamp created_at
    }
    PLAN_RESPONSES {
        uuid plan_id PK, FK
        uuid user_id PK, FK
        timestamp responded_at
    }
    PLAN_RESPONSE_SLOTS {
        uuid plan_id PK, FK
        uuid user_id PK, FK
        uuid slot_id PK, FK
    }

    USERS ||--o{ GROUPS : creates
    USERS ||--o{ GROUP_MEMBERSHIPS : joins
    GROUPS ||--o{ GROUP_MEMBERSHIPS : contains
    GROUPS ||--o{ GROUP_INVITES : issues
    USERS ||--o{ GROUP_INVITES : creates
    USERS ||--o{ CALENDAR_EVENTS : owns
    USERS ||--o{ TODOS : owns
    USERS ||--o{ WEEKLY_BUSY_BLOCKS : defines
    GROUPS ||--o{ GROUP_PLANS : contains
    USERS ||--o{ GROUP_PLANS : proposes
    GROUP_PLANS ||--o{ PLAN_PARTICIPANTS : snapshots
    USERS ||--o{ PLAN_PARTICIPANTS : eligible_for
    GROUP_PLANS ||--o{ PLAN_SLOTS : offers
    PLAN_PARTICIPANTS ||--o| PLAN_RESPONSES : submits
    PLAN_RESPONSES ||--o{ PLAN_RESPONSE_SLOTS : selects
    PLAN_SLOTS ||--o{ PLAN_RESPONSE_SLOTS : selected_by
    PLAN_SLOTS o|--o| GROUP_PLANS : confirmed_as
```

## Table definitions and constraints

| Table | Important columns and rules |
| --- | --- |
| `users` | Internal UUIDv7 `id`; unique `clerk_user_id` from Clerk's verified `sub`; `display_name`, optional `avatar_url`, IANA `time_zone`, timestamps. Keep a Konflux ID separate from Clerk's user ID so the auth provider can change without rewriting all foreign keys. |
| `groups` | UUIDv7 `id`, `name`, `created_by` FK to `users`, timestamps. Do not also store a member ID array. |
| `group_memberships` | Composite primary key `(group_id, user_id)`; `role` is `owner` or `member`; `availability_visibility` is `hidden`, `busy_only`, `titles`, or `full`; `joined_at`. One active membership per user/group. |
| `group_invites` | UUIDv7 ID, group and creator FKs, unique `code_hash`, created/expiry/revocation timestamps. Store only a cryptographic hash of the invite secret. Raw code is returned once to the creator for sharing. |
| `calendar_events` | UUIDv7 ID, `owner_id`, title/details, `starts_at` and `ends_at` as `TIMESTAMPTZ`, `blocks_availability` default true, timestamps. Require `ends_at > starts_at`. No `plan_id`: confirmed plans are read from plan tables to avoid duplicated time data. |
| `todos` | UUIDv7 ID, `owner_id`, title, nullable SQL `DATE` `due_date`, `is_completed` boolean default false, visibility enum `hidden`, `titleOnly`, or `public`, timestamps. A to-do is user-owned and not scheduled on a calendar day; its due date is optional and does not block availability. |
| `weekly_busy_blocks` | UUIDv7 ID, user FK, ISO weekday 1–7, local start/end minutes (0–1439, end after start), timestamps. Interpret against the user's IANA time zone. |
| `group_plans` | UUIDv7 ID, group and creator FKs, title, duration minutes, search date range, status `draft`, `voting`, `confirmed`, or `cancelled`, nullable `confirmed_slot_id`, timestamps. Date range and duration are validated. |
| `plan_participants` | Composite key `(plan_id, user_id)` snapshots active group members when proposal is created. A later group join does not make that user eligible to vote on the existing plan. |
| `plan_slots` | UUIDv7 ID, plan FK, `starts_at` / `ends_at` as `TIMESTAMPTZ`, created timestamp. Require a positive interval and interval length equal to plan duration. Unique interval per plan. Add `UNIQUE(plan_id, id)` to support same-plan foreign keys. |
| `plan_responses` | Composite key `(plan_id, user_id)`, `responded_at`, composite FK to `plan_participants`. At most one current response per eligible participant. An empty selection still represents a submitted response. |
| `plan_response_slots` | Composite key `(plan_id, user_id, slot_id)`. Composite FKs ensure the response exists and the selected slot belongs to the same plan. Re-submitting replaces the member's prior selected slots atomically. |

The `confirmed_slot_id` must refer to a `plan_slots` row belonging to that same plan. Enforce this with a composite foreign key from `(group_plans.id, confirmed_slot_id)` to `(plan_slots.plan_id, plan_slots.id)` where supported by the migration order; also validate it in the transactional confirmation service. A confirmed plan's calendar item is a read-model union of personal `calendar_events` and its confirmed slot.

## Agreed business rules

### Membership and schedule visibility

- Memberships are canonical. Group detail/card member counts are derived from active `group_memberships`.
- `hidden` availability makes a member unavailable for every candidate plan slot. They remain in the group and participant denominator; their private reason/details are never returned.
- `busy_only` contributes busy intervals but reveals no event titles/details. `titles` and `full` follow the existing group visibility UI; the backend returns only fields authorized by the group/member setting.
- A personal calendar event with `blocks_availability = true` conflicts with candidate slots. Todos never conflict with plan availability.

### Plans and votes

- Creating a proposal snapshots current group members into `plan_participants`. Members who join later do not vote on this proposal and are not included in its voting denominator. An RSVP/acceptance flow for late joiners is outside this first schema.
- The proposer is automatically recorded as responding available for every offered slot at proposal creation, matching the current mock store.
- Every eligible member may select any number of proposed slots, including zero to mean no offered time works. A later submission replaces their previous response.
- Only the plan creator may confirm. The plan must still be voting, the selected slot must belong to the plan, and at least one valid participant response must include the slot. There is no extra majority threshold in the current store.
- Confirmation updates `group_plans.status` and `confirmed_slot_id` in one database transaction. The calendar reads the selected plan slot; do not insert a duplicate into `calendar_events`.

### To-do visibility

There are exactly three persisted visibility values:

- `hidden`: only the owner sees the to-do.
- `titleOnly`: permitted group viewers see its title only.
- `public`: permitted group viewers see the to-do's title, due date, and completion state.

The API enforces access; hiding fields only in the mobile UI is not sufficient. Treat `public` as shared within the owner's groups, not globally discoverable, unless the product later explicitly adds a public directory.

## Storage and migration conventions

- Generate internal primary keys in PostgreSQL using `uuidv7()` on PostgreSQL 18. Pass UUIDs as JSON strings.
- Use `TIMESTAMPTZ` for instants, serialize ISO 8601 UTC timestamps, and store local date-only concepts such as a to-do due date as `DATE`.
- Use named enums or checked text values for statuses and visibility. For the initial phase, checked text columns keep migrations easy to evolve; validate enum values in DTOs and database constraints.
- Add Flyway migrations in order (`V1__initial_schema.sql`, etc.). Set Hibernate DDL mode to `validate`, never `update` outside disposable experiments.
- Index access paths such as memberships by `(user_id, group_id)`, plans by `(group_id, status, created_at)`, events by `(owner_id, starts_at)`, and todos by `(owner_id, is_completed, due_date)`; confirm with queries and `EXPLAIN` as data grows.
- Do not seed mock identities in any production profile. Add deterministic seed data only in local/test environments.

## Migration from the mobile mock stores

| Mobile store concept | Database representation |
| --- | --- |
| `group-store.groups` | `groups` |
| `group-store.memberships` | `group_memberships` |
| `group-store.invites` | `group_invites` |
| `event-store.events` | `calendar_events` |
| `todo-store.todos` | `todos` |
| `availability-store.weeklyBusyBlocks` | `weekly_busy_blocks` |
| `plan-store.plans` | `group_plans`, `plan_participants`, and `plan_slots` |
| `plan-store.responses` | `plan_responses` and `plan_response_slots` |

When wiring the app, translate its old mock todo privacy strings to the three canonical values and remove the fixed `CURRENT_USER_ID`. The authenticated Clerk subject maps to a backend `users.id`.

## Official references

- [PostgreSQL supported versions](https://www.postgresql.org/support/versioning/)
- [PostgreSQL 18 UUID generation](https://www.postgresql.org/docs/18/functions-uuid.html)
- [Spring Data JPA reference](https://docs.spring.io/spring-data/jpa/reference/)
