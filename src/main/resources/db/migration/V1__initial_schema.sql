CREATE TABLE users (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    clerk_user_id text NOT NULL UNIQUE,
    display_name text NOT NULL,
    avatar_url text,
    time_zone text NOT NULL DEFAULT 'UTC',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE groups (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    name text NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 100),
    created_by uuid NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE group_memberships (
    group_id uuid NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role text NOT NULL CHECK (role IN ('owner', 'member')),
    availability_visibility text NOT NULL DEFAULT 'busy_only'
        CHECK (availability_visibility IN ('hidden', 'busy_only', 'titles', 'full')),
    joined_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (group_id, user_id)
);
CREATE INDEX idx_group_memberships_user_group ON group_memberships(user_id, group_id);

CREATE TABLE group_invites (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    group_id uuid NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    created_by uuid NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    code_hash text NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz,
    revoked_at timestamptz,
    CHECK (expires_at IS NULL OR expires_at > created_at)
);
CREATE INDEX idx_group_invites_group ON group_invites(group_id);

CREATE TABLE calendar_events (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title text NOT NULL CHECK (length(trim(title)) BETWEEN 1 AND 200),
    details text,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    blocks_availability boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at)
);
CREATE INDEX idx_calendar_events_owner_start ON calendar_events(owner_id, starts_at);

CREATE TABLE todos (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title text NOT NULL CHECK (length(trim(title)) BETWEEN 1 AND 200),
    due_date date,
    is_completed boolean NOT NULL DEFAULT false,
    visibility text NOT NULL DEFAULT 'hidden' CHECK (visibility IN ('hidden', 'titleOnly', 'public')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_todos_owner_completion_due ON todos(owner_id, is_completed, due_date);

CREATE TABLE weekly_busy_blocks (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    weekday smallint NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    starts_at_minute smallint NOT NULL CHECK (starts_at_minute BETWEEN 0 AND 1439),
    ends_at_minute smallint NOT NULL CHECK (ends_at_minute BETWEEN 1 AND 1440),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at_minute > starts_at_minute),
    UNIQUE (user_id, weekday, starts_at_minute, ends_at_minute)
);
CREATE INDEX idx_weekly_busy_blocks_user_weekday ON weekly_busy_blocks(user_id, weekday, starts_at_minute);

CREATE TABLE group_plans (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    group_id uuid NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    created_by uuid NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    title text NOT NULL CHECK (length(trim(title)) BETWEEN 1 AND 200),
    duration_minutes integer NOT NULL CHECK (duration_minutes BETWEEN 1 AND 10080),
    search_from date NOT NULL,
    search_until date NOT NULL,
    status text NOT NULL DEFAULT 'voting' CHECK (status IN ('draft', 'voting', 'confirmed', 'cancelled')),
    confirmed_slot_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (search_until >= search_from),
    CHECK ((status = 'confirmed') = (confirmed_slot_id IS NOT NULL))
);
CREATE INDEX idx_group_plans_group_status_created ON group_plans(group_id, status, created_at DESC);

CREATE TABLE plan_participants (
    plan_id uuid NOT NULL REFERENCES group_plans(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    added_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (plan_id, user_id)
);
CREATE INDEX idx_plan_participants_user_plan ON plan_participants(user_id, plan_id);

CREATE TABLE plan_slots (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    plan_id uuid NOT NULL REFERENCES group_plans(id) ON DELETE CASCADE,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at),
    UNIQUE (plan_id, id),
    UNIQUE (plan_id, starts_at, ends_at)
);
CREATE INDEX idx_plan_slots_plan_start ON plan_slots(plan_id, starts_at);

ALTER TABLE group_plans
    ADD CONSTRAINT fk_group_plans_confirmed_slot
    FOREIGN KEY (id, confirmed_slot_id) REFERENCES plan_slots(plan_id, id)
    DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE plan_responses (
    plan_id uuid NOT NULL,
    user_id uuid NOT NULL,
    responded_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (plan_id, user_id),
    FOREIGN KEY (plan_id, user_id) REFERENCES plan_participants(plan_id, user_id) ON DELETE CASCADE
);

CREATE TABLE plan_response_slots (
    plan_id uuid NOT NULL,
    user_id uuid NOT NULL,
    slot_id uuid NOT NULL,
    PRIMARY KEY (plan_id, user_id, slot_id),
    FOREIGN KEY (plan_id, user_id) REFERENCES plan_responses(plan_id, user_id) ON DELETE CASCADE,
    FOREIGN KEY (plan_id, slot_id) REFERENCES plan_slots(plan_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_plan_response_slots_slot ON plan_response_slots(plan_id, slot_id);
