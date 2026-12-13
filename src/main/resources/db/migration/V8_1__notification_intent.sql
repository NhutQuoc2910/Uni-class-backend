CREATE TABLE notification_intent (
    id uuid PRIMARY KEY,
    recipient varchar(320) NOT NULL,
    class_id uuid NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    category varchar(40) NOT NULL,
    legacy_id varchar(100),
    created_at timestamptz NOT NULL,
    queue_email boolean NOT NULL,
    next_attempt timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX notification_intent_due_idx ON notification_intent(next_attempt, id);
GRANT SELECT, INSERT, UPDATE, DELETE ON notification_intent TO uniclass_app;
