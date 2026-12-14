ALTER TABLE users ADD COLUMN archived_at timestamptz;
ALTER TABLE users ADD CONSTRAINT users_archived_must_be_locked
    CHECK (archived_at IS NULL OR status = 'LOCKED');

ALTER TABLE academic_units ADD COLUMN archived_at timestamptz;

CREATE TABLE admin_audit_events (
    id uuid PRIMARY KEY,
    actor_id uuid NOT NULL,
    target_id text NOT NULL,
    resource_type text NOT NULL,
    action text NOT NULL,
    occurred_at timestamptz NOT NULL,
    changed_fields text[] NOT NULL
);

CREATE INDEX admin_audit_events_time_idx
    ON admin_audit_events (occurred_at DESC, id DESC);
CREATE INDEX admin_audit_events_resource_idx
    ON admin_audit_events (resource_type, target_id, occurred_at DESC, id DESC);

GRANT INSERT, UPDATE ON academic_units TO uniclass_app;
GRANT SELECT, INSERT ON admin_audit_events TO uniclass_app;
