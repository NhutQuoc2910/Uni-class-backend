CREATE TABLE IF NOT EXISTS notification_deadline_claims (assignment_id uuid NOT NULL, student_id uuid NOT NULL, PRIMARY KEY (assignment_id, student_id));

GRANT SELECT, INSERT, UPDATE, DELETE ON notification_deadline_claims TO uniclass_app;
