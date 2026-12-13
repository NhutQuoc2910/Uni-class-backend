CREATE TABLE IF NOT EXISTS notification_event (
 id uuid PRIMARY KEY, recipient varchar(320) NOT NULL, class_id uuid NOT NULL,
 title text NOT NULL, body text NOT NULL, category varchar(40) NOT NULL,
 legacy_id varchar(100), created_at timestamptz NOT NULL, unread boolean NOT NULL,
 email_status varchar(20) NOT NULL, attempts integer NOT NULL, next_attempt timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS notification_event_recipient_idx ON notification_event(recipient, created_at DESC);
CREATE INDEX IF NOT EXISTS notification_event_email_idx ON notification_event(email_status, next_attempt);

GRANT SELECT, INSERT, UPDATE, DELETE ON notification_event TO uniclass_app;
